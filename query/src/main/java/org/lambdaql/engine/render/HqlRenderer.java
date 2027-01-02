package org.lambdaql.engine.render;

import org.lambdaql.query.RenderedQuery;
import org.lambdaql.i18n.LqlMessage;
import org.lambdaql.exception.LambdaAnalysisException;
import org.lambdaql.engine.ir.ArithOp;
import org.lambdaql.engine.ir.Assignment;
import org.lambdaql.engine.ir.CmpOp;
import org.lambdaql.engine.ir.Expr;
import org.lambdaql.engine.ir.FetchPath;
import org.lambdaql.engine.ir.Pred;
import org.lambdaql.engine.ir.SortItem;
import org.lambdaql.engine.sem.EntityModel;
import org.lambdaql.engine.sem.HostEvaluator;
import org.lambdaql.query.Direction;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Builds HQL text from normalized conditions (ROADMAP 3.6 and 3.9).
 * <ul>
 *   <li>Association paths in a condition become {@code JOIN}s (inner join, author decision 2026-11-12, D36).
 *       A path that ends at the id of an association uses the foreign key column without a join.
 *       To find rows without the association, compare the association itself: {@code o.getCustomer() == null}.
 *       When the condition can be true for a row without the association (a null guard such as
 *       {@code o.getCustomer() == null || o.getCustomer().getName().equals(x)}), that path is a
 *       {@code LEFT JOIN} instead, so the result is the same as in Java ({@link JoinPlanner}).</li>
 *   <li>Constants written in the lambda code (numbers, strings, {@code true}/{@code false}, {@code null}) are written
 *       into the HQL as literals. Captured and computed values are always bind parameters.
 *       So the value source decides, not the value type (author decision 2026-11-12).</li>
 *   <li>A null-safe compare with a parameter becomes {@code x = :p} or {@code x is null}, depending on the value.
 *       The column is never wrapped in a function, so an index can be used (SARGable, 3.9).</li>
 *   <li>Association paths used only for sorting become {@code LEFT JOIN}s, so rows without the association
 *       are not lost (S8, D36). If a condition already joined the same path, that inner join is reused.</li>
 *   <li>Sort keys get an explicit {@code nulls first}/{@code nulls last} unless the key can never be NULL.
 *       {@code asc} puts NULL first and {@code desc} puts NULL last (D16, the same as Java
 *       {@code Comparator.nullsFirst}). Hibernate drops the clause when it is the database default (H2, MariaDB)
 *       and emulates it when the database has no such syntax (MariaDB), so the order is the same everywhere.</li>
 *   <li>A paged query gets {@code <id> asc} as the last key when the keys do not contain the id (S9),
 *       so rows do not move between pages.</li>
 *   <li>A to-one fetch path ({@link #withFetch}) makes the join of its path a fetch join in the entity select (D87):
 *       an inner join of a condition becomes {@code join fetch}, a left join (null guard or sort path) becomes
 *       {@code left join fetch}, and a path with no join gets {@code left join fetch}, so no row is lost.</li>
 * </ul>
 * One renderer instance renders one query; it collects joins and parameters.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java">SelectQueryTest</a>):
 * {@snippet class="org.lambdaql.query.SelectQueryTest" region="to-hql"}
 */
public final class HqlRenderer {

    private final EntityModel model;
    private final HostEvaluator evaluator;
    private final Map<String, Join> joins = new LinkedHashMap<>();
    private final Map<String, Object> params;
    /** Alias of root entities ({@code e0}); a nested select of a DML statement uses {@code x0}. */
    private final String rootPrefix;
    /** Alias prefix of joins ({@code j1}); a nested select of a DML statement uses {@code k1}. */
    private final String joinPrefix;
    /** The renderer of the outer query when this one renders a subquery (ROADMAP M8), else null. */
    private HqlRenderer parent;
    /** The query root of the subquery this renderer renders, or -1. */
    private int ownRoot = -1;
    private Class<?> ownRootClass;      // the entity of ownRoot (a subquery root)
    private Map<Integer, Class<?>> ownJoined = Map.of();   // roots joined inside a subquery (D51)
    private java.util.Set<Integer> ownLeftJoined = java.util.Set.of();   // the ones with a left join
    /** The joined root whose ON condition is being rendered, or -1. Its own path joins come after the ON condition. */
    private int onRoot = -1;
    /** A subquery renderer that read a column of an outer root (a correlated subquery). */
    private boolean correlated;
    /** The target entity while rendering an UPDATE (U22), else null. */
    private Class<?> updateRoot;
    private Class<?> mainRootClass;     // the entity (or row type) of root 0

    /** The entity class of a root, for reading the mapping of a path (A4). Null when it is not known. */
    private Class<?> rootClass(int root) {
        if (root == ownRoot && ownRootClass != null) return ownRootClass;
        if (ownJoined.containsKey(root)) return ownJoined.get(root);
        if (parent != null) return parent.rootClass(root);
        if (root == 0) return mainRootClass;
        if (root >= 1 && root <= entityJoins.size()) return entityJoins.get(root - 1).entity();
        return null;
    }

    /**
     * A5: a sort key that is a unique, never-NULL column of the main entity ({@code @Column(unique = true)} or Hibernate
     * {@code @NaturalId}) orders every row, so paging needs no id tie-breaker. A nullable unique column can hold NULL in
     * many rows, so it does not count.
     */
    private static boolean uniqueKey(Class<?> root, Expr.Column c) {
        if (c.path().size() != 1 || !c.nonNull() || root == null) return false;
        String name = c.path().get(0);
        Map<String, Boolean> known = UNIQUE_KEYS.get(root);
        Boolean unique = known.get(name);
        if (unique == null) {
            unique = declaredUnique(root, name);
            known.putIfAbsent(name, unique);
        }
        return unique;
    }

    /**
     * The answer of {@link #uniqueKey} by entity class and property name. It depends only on the class, and reading
     * every field and method again cost about 0.5 µs per paged, sorted query on a small entity (benchmark, 2027-01-01).
     */
    private static final ClassValue<Map<String, Boolean>> UNIQUE_KEYS = new ClassValue<>() {
        @Override
        protected Map<String, Boolean> computeValue(Class<?> type) {
            return new java.util.concurrent.ConcurrentHashMap<>();
        }
    };

    private static boolean declaredUnique(Class<?> root, String name) {
        String cap = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        for (Class<?> k = root; k != null && k != Object.class; k = k.getSuperclass()) {
            for (java.lang.reflect.Field f : k.getDeclaredFields()) {
                if (f.getName().equals(name) && unique(f.getAnnotations())) return true;
            }
            for (java.lang.reflect.Method m : k.getDeclaredMethods()) {
                if ((m.getName().equals("get" + cap) || m.getName().equals("is" + cap)) && unique(m.getAnnotations())) return true;
            }
        }
        return false;
    }

    private static boolean unique(java.lang.annotation.Annotation[] annotations) {
        for (java.lang.annotation.Annotation a : annotations) {
            if (a instanceof jakarta.persistence.Column col && col.unique()) return true;
            if (a.annotationType().getName().equals("org.hibernate.annotations.NaturalId")) return true;
        }
        return false;
    }

    /**
     * Tells whether a root can have no row: the root of a {@code left join} (of this query, of a subquery, or of an outer
     * query). All its columns are NULL then, also the id and the primitive columns.
     *
     * <p>Example: in {@code from(Customer.class).leftJoin(Order.class, ...)}, root 1 (the order) is nullable, so
     * {@code o.getId() == null} is a real condition ({@code e1.id is null}).
     *
     * @param root the root index
     * @return {@code true} for the root of a left join
     */
    private boolean nullableRoot(int root) {
        if (parent != null) {
            if (root == ownRoot) return false;
            return ownJoined.containsKey(root) ? ownLeftJoined.contains(root) : parent.nullableRoot(root);
        }
        return root >= 1 && root <= entityJoins.size() && entityJoins.get(root - 1).left();
    }

    private boolean allStepsRequired(Expr.Column c) {
        for (int i = 0; i < c.path().size() - 1; i++) {
            if (c.association().get(i) && !requiredStep(c, i)) return false;
        }
        return true;
    }

    /**
     * Checks if step {@code i} of a path is an association that can never be missing ({@code optional = false}):
     * then a sort or select path through it keeps every row with an inner join too (ROADMAP D48, A4).
     */
    private boolean requiredStep(Expr.Column c, int i) {
        Class<?> owner = rootClass(c.root());
        List<String> names = c.path();
        for (int k = 0; k < i && owner != null; k++) {
            owner = model.property(owner, names.get(k)).map(EntityModel.Property::javaType).orElse(null);
        }
        if (owner == null) return false;
        return model.property(owner, names.get(i))
                .map(p -> p.kind() == EntityModel.Kind.ASSOCIATION && p.nonNull()).orElse(false);
    }
    private Object[] captured = new Object[0];
    /** The captured values computed so far, by captured values and place; shared by the renderers of one statement. */
    private final EvalMemo evaluated;
    /**
     * Records the value reads, decisions, bindings and logs of this statement for the HQL shape cache, or null to record
     * nothing. The renderers of one statement (subqueries, inner queries) share the trace of the top renderer.
     */
    private RenderTrace trace;
    /**
     * {@code true} while the verify mode of the shape cache ({@link ShapeVerify}) renders a hit again to compare it:
     * then no log message is written (the hit wrote them), and every captured value must come from
     * {@link #evaluated} (the hit computed them). The renderers of one statement share it.
     */
    private boolean quiet;
    /**
     * {@code true} while verify mode renders a call whose replay threw ({@link #verified}): a value that failed to be
     * computed is not in {@link #evaluated}, so {@link #read} may compute a missing value once, to get the same error.
     * The renderers of one statement share it.
     */
    private boolean readFailed;
    /** The error of a replay in verify mode, until {@link #verified} compares it with the rendering; else null. */
    private RuntimeException replayError;
    private boolean leftJoins;
    /** The target entity while rendering UPDATE/DELETE (association paths become subqueries), else null. */
    private Class<?> dmlRoot;
    private int subqueries;
    private boolean collectGuards;
    /** Association prefixes used by a DML condition: key → the foreign key column to check for NOT NULL. */
    private Map<String, Expr.Column> dmlGuards = Map.of();     // made on first use: only UPDATE/DELETE paths add
    /** Entities read by subqueries of this statement, kept on the top renderer (U17). */
    private java.util.Set<Class<?>> subqueryReads = java.util.Set.of();   // made on first use: most have no subquery
    private java.util.Set<String> whereLeftJoins = java.util.Set.of();

    /**
     * A join made for a path.
     *
     * @param alias the alias, for example {@code j1}
     * @param left  {@code true} for {@code left join} (sort-only path), {@code false} for {@code join}
     * @param root  the root the path starts at
     * @param fetch {@code true} for a fetch join ({@code join fetch}, D87): the association is loaded with the row
     */
    private record Join(String alias, boolean left, int root, boolean fetch) {
        /** The join words before the path: {@code " left join fetch "}, {@code " join "} ... */
        String keyword() {
            return (left ? " left join " : " join ") + (fetch ? "fetch " : "");
        }
    }

    /** The to-one paths to fetch in the entity select (D87), or empty. */
    private List<FetchPath> fetches = List.of();

    /**
     * Fetches to-one associations in the entity select (D87): the join of each path becomes a fetch join, so the
     * association is loaded by the same query. {@code count} and {@code exists} ignore the paths.
     * <ul>
     *   <li>A path that a condition joins with an inner join (D36) gives {@code join fetch e0.customer j1}; the
     *       condition keeps the alias {@code j1}.</li>
     *   <li>A path joined with a left join (null guard, D36, or sort path, D48) gives {@code left join fetch}.</li>
     *   <li>Any other path gives {@code left join fetch}, so rows without the association stay.</li>
     * </ul>
     * Every step of a longer path ({@code customer.region}) is a fetch join, and each path has one alias.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/FetchQueryTest.java">FetchQueryTest</a>):
     * {@snippet class="org.lambdaql.query.FetchQueryTest" region="fetch-to-one"}
     * The HQL is {@code select e0 from Order e0 left join fetch e0.customer j1}.
     *
     * @param toOne the to-one paths, each from root 0 or a joined root; an empty list fetches nothing
     * @return this renderer
     * @throws NullPointerException if {@code toOne} is null
     */
    public HqlRenderer withFetch(List<FetchPath> toOne) {
        this.fetches = List.copyOf(toOne);
        return this;
    }

    /**
     * Marks the joins of the fetch paths as fetch joins, after the conditions and sort keys made their joins: an
     * existing join keeps its alias and kind, a missing one is added as a left join (D87 6.1).
     */
    private void addFetchJoins() {
        for (FetchPath path : fetches) fetchJoins(aliasOf(path.root()), path.root(), path.names());
    }

    /**
     * Makes each step of a to-one path a fetch join, from an alias: an existing join keeps its alias and kind, a missing
     * one is added as a left join, so no row is lost.
     *
     * @param from  the alias the path starts at, for example {@code e0} or {@code j1}
     * @param root  the root of that alias, for the place of the joins in the from clause
     * @param names the property names of the path
     */
    private void fetchJoins(String from, int root, List<String> names) {
        String expr = from;
        for (String name : names) {
            String key = expr + "." + name;
            Join old = joins.get(key);
            Join join = old == null
                    ? new Join(joinPrefix + (joins.size() + 1), true, root, true)
                    : new Join(old.alias(), old.left(), old.root(), true);
            joins.put(key, join);           // an existing key keeps its place in the from clause
            expr = join.alias();
        }
    }

    /**
     * A to-one path to fetch past an entity in the select list (D87 6.4): the path continues from the selected value
     * {@code column}, which is the entity itself ({@code o}, {@code c}) or an association path
     * ({@code i.getOrder()}).
     *
     * <p>Example: for {@code select(i -> new ItemView(i.getId(), i.getOrder()))} and
     * {@code fetch(i -> i.getOrder().getCustomer())}, the select fetch is {@code SelectFetch(1, [customer])}.
     *
     * @param column the index of the selected value, from 0
     * @param names  the property names from that value, for example {@code [customer]}
     */
    public record SelectFetch(int column, List<String> names) {
        /** Makes an unmodifiable copy of the names. */
        public SelectFetch {
            names = List.copyOf(names);
        }
    }

    /** The to-one paths to fetch past selected entities in a value select (D87 6.4), or empty. */
    private List<SelectFetch> selectFetches = List.of();

    /**
     * Fetches to-one associations of the entities in a value select ({@link #values}, D87 6.4). Hibernate fetches an
     * association only when its owner is in the select list (measured: "the owner of the fetched association was not
     * present in the select list"), so the fetch joins start at the selected entity:
     * <ul>
     *   <li>A selected entity itself ({@code o}, {@code c} of a join) gives {@code left join fetch e0.customer j1}.</li>
     *   <li>A selected association path ({@code i.getOrder()}) is written with an alias join instead of the path
     *       ({@code select j1 ... join e0.order j1}), and the fetch join starts at that alias
     *       ({@code left join fetch j1.customer j2}). The alias join is the join that a condition or sort key already
     *       made for the path, else an inner join: Hibernate joins a selected path {@code e0.order} the same way
     *       (measured on Hibernate 6.6 and 7), so the rows are the same as without fetch.</li>
     * </ul>
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/FetchQueryTest.java">FetchQueryTest</a>):
     * {@snippet class="org.lambdaql.query.FetchQueryTest" region="fetch-projection-to-one"}
     * The HQL is {@code select e0.id, j1 from Item e0 join e0.order j1 left join fetch j1.customer j2}.
     *
     * @param fetches the paths, each past a selected entity; an empty list fetches nothing
     * @return this renderer
     * @throws NullPointerException if {@code fetches} is null
     */
    public HqlRenderer withSelectFetch(List<SelectFetch> fetches) {
        this.selectFetches = List.copyOf(fetches);
        return this;
    }

    /**
     * Writes the selected entities that have a select fetch as aliases, and adds the fetch joins (D87 6.4). Runs after
     * the conditions and sort keys made their joins, so a selected path uses the join they made (as Hibernate does
     * for a path in the select list).
     *
     * @param exprs the selected values
     * @param cols  the rendered values; the entries of the selected paths are filled here
     */
    private void addSelectFetchJoins(List<Expr> exprs, List<String> cols) {
        for (SelectFetch f : selectFetches) {
            Expr e = exprs.get(f.column());
            int root = e instanceof Expr.Root r ? r.root() : ((Expr.Column) e).root();
            if (cols.get(f.column()) == null) cols.set(f.column(), selectedAlias((Expr.Column) e));
            fetchJoins(cols.get(f.column()), root, f.names());
        }
    }

    /**
     * Checks if a selected path ends at an association, so its value is an entity: {@code o.getCustomer()}, not
     * {@code o.getCustomer().getId()} (that one is the foreign key column).
     */
    private static boolean selectsEntity(Expr.Column c) {
        return !c.idPath() && c.association().get(c.path().size() - 1);
    }

    /**
     * Joins every step of a selected association path and gives the alias of the last one. A step that already has a
     * join keeps it (a join of {@code where} too, R24); a missing step is a left join, so rows without the association
     * stay (rule J1, D90), and an inner join if the association is required ({@code optional = false}, A4).
     *
     * @param c the selected path, for example {@code i.getOrder()}
     * @return the alias of the selected entity, for example {@code j1}
     */
    private String selectedAlias(Expr.Column c) {
        String expr = aliasOf(c.root());
        List<String> names = c.path();
        boolean missing = nullableRoot(c.root());         // the step before can be missing: then this one can be too
        for (int i = 0; i < names.size(); i++) {
            boolean last = i == names.size() - 1;
            if (!last && !c.association().get(i)) {
                expr = expr + "." + names.get(i);       // a step inside an embedded value
                continue;
            }
            String key = expr + "." + names.get(i);
            boolean left = missing || !requiredStep(c, i) || whereLeftJoins.contains(JoinPlanner.key(c.root(), names.subList(0, i + 1)));
            int owner = c.root();
            Join join = joins.computeIfAbsent(key, k -> new Join(joinPrefix + (joins.size() + 1), left, owner, false));
            missing = join.left();
            expr = join.alias();
        }
        return expr;
    }

    /**
     * An entity join of an explicit join query (ROADMAP D44): {@code [left] join Customer e1 on ...}.
     *
     * @param entity the joined entity class (root 1, 2 ... in join order)
     * @param left   {@code true} for {@code left join}
     * @param on     the join condition, with the captured values of its lambda; null for {@code cross join} (D45)
     */
    public record JoinBound(Class<?> entity, boolean left, Bound on, JoinSource source) {
        /**
         * An entity join.
         *
         * @param entity the joined entity class
         * @param left   {@code true} for a left join
         * @param on     the join condition, or null for a cross join
         */
        public JoinBound(Class<?> entity, boolean left, Bound on) {
            this(entity, left, on, null);
        }
    }

    /**
     * Writes the table of a joined derived table or CTE (ROADMAP D44 extension): {@code (select ...)}, or the name of a
     * CTE that it adds with {@link #addCte}. Not public API.
     */
    @FunctionalInterface
    public interface JoinSource {
        /**
         * Writes the table.
         *
         * @param outer the renderer of the statement
         * @return the text after {@code join}
         */
        String render(HqlRenderer outer);
    }

    private List<JoinBound> entityJoins = List.of();
    private HqlRenderer statementOwner;   // of an inner query: the renderer that writes the "with" part
    private String source;          // a derived table "(select ...)" or a CTE name, instead of the entity name
    private Map<String, String> ctes = Map.of();    // "with t as (...), t2 as (...)" before the select; made on first use
    private Map<Object, String> cteNames;   // CTE source -> name (reuse); made on first use, most statements have no CTE
    private boolean distinctRows;   // select distinct e0 (explicit join results)
    private List<String> aliases = List.of();

    /**
     * Makes a renderer for the inner query of a derived table or CTE (ROADMAP M8-2). It shares the parameters with this
     * renderer and uses other alias prefixes ({@code d0}, {@code dj1}), so the names never clash.
     *
     * @return the inner renderer
     */
    public HqlRenderer nested() {
        return makeNested();
    }

    /**
     * Tells whether this renderer writes an inner query made with {@link #nested}.
     *
     * <p>Example: {@code outer.nested().inner()} is {@code true}.
     *
     * @return {@code true} for the query of a derived table, a CTE or a union
     */
    public boolean inner() {
        return statementOwner != null;
    }

    private HqlRenderer makeNested() {
        HqlRenderer inner = new HqlRenderer(model, evaluator, params, "d", "dj", evaluated, trace);
        inner.quiet = quiet;
        inner.readFailed = readFailed;
        inner.statementOwner = this;
        return inner;
    }

    /**
     * Reads from a derived table or a CTE instead of an entity (ROADMAP M8-2).
     *
     * A CTE is added with {@link #addCte} first.
     *
     * @param source {@code (select ...)} for a derived table, or the CTE name
     * @return this renderer
     */
    public HqlRenderer withSource(String source) {
        this.source = source;
        return this;
    }

    /**
     * Adds a CTE to the {@code with} part of the statement.
     *
     * @param name the wanted name; a number is added when it is already used ({@code t}, {@code t2}, ...)
     * @param body the query of the CTE
     * @return the name to read the CTE by
     */
    public String addCte(String name, String body) {
        return addCte(null, name, () -> body);
    }

    /**
     * Adds a CTE once per source: the same CTE used twice in one statement is written once and read by one name.
     *
     * @param key  the CTE source (same object, same CTE), or null for a new CTE every time
     * @param name the wanted name
     * @param body writes the query of the CTE; called only the first time for a key
     * @return the name to read the CTE by
     */
    public String addCte(Object key, String name, java.util.function.Supplier<String> body) {
        HqlRenderer top = this;
        while (top.parent != null || top.statementOwner != null) top = top.parent != null ? top.parent : top.statementOwner;
        if (key != null && top.cteNames != null && top.cteNames.containsKey(key)) return top.cteNames.get(key);
        String text = body.get();
        String unique = name;
        for (int i = 2; top.ctes.containsKey(unique); i++) unique = name + i;
        if (top.ctes.isEmpty()) top.ctes = new LinkedHashMap<>();
        top.ctes.put(unique, text);
        if (key != null) {
            if (top.cteNames == null) top.cteNames = new java.util.IdentityHashMap<>();
            top.cteNames.put(key, unique);
        }
        return unique;
    }

    /**
     * Makes an entity select {@code select distinct e0} and its count {@code count(distinct e0)}: the rows of the main
     * entity without the repeats that a join gives (ROADMAP D44 extension).
     *
     * @param distinct {@code true} for distinct rows
     * @return this renderer
     */
    public HqlRenderer withDistinct(boolean distinct) {
        this.distinctRows = distinct;
        return this;
    }

    /**
     * Names the selected values ({@code select a as customerId, ...}), for the inner query of a derived table or CTE (J6).
     *
     * @param aliases the names in select order
     * @return this renderer
     */
    public HqlRenderer withAliases(List<String> aliases) {
        this.aliases = aliases.stream().map(org.lambdaql.engine.sem.RowModel::columnName).toList();
        return this;
    }

    /**
     * Makes a statement from a text that inner renderers wrote ({@link #nested}): their parameters and CTEs are added.
     *
     * <p>Example: {@code outer.statement("select ... union all select ...")} (ROADMAP D97).
     *
     * @param text the query text
     * @return the HQL and its parameters
     */
    public RenderedQuery statement(String text) {
        return finish(new StringBuilder(text));
    }

    private RenderedQuery finish(StringBuilder hql) {
        if (ctes.isEmpty()) return new RenderedQuery(hql.toString(), handOver());
        List<String> defs = new ArrayList<>();
        ctes.forEach((name, body) -> defs.add(name + " as (" + body + ")"));
        String text = "with " + String.join(", ", defs) + " " + hql;
        return new RenderedQuery(text, handOver());
    }

    /**
     * Gives the parameters to the rendered query without copying them: one renderer renders one query (see the class
     * comment), so nothing is added after this. Copying them was about 1.5% of a byId query's time (profile,
     * 2027-01-01). A second statement from the same renderer is refused, because it would add to the map the first
     * query already holds.
     */
    private Map<String, Object> handOver() {
        if (handedOver) throw new IllegalStateException("one HqlRenderer renders one statement");
        handedOver = true;
        return java.util.Collections.unmodifiableMap(params);
    }

    /** Set when {@link #handOver()} gave the parameters to a rendered query. */
    private boolean handedOver;

    /**
     * Adds the entity joins of an explicit join query (ROADMAP D44). The joined entities are roots 1, 2 ...
     *
     * @param entityJoins the joins in order
     * @return this renderer
     */
    public HqlRenderer withJoins(List<JoinBound> entityJoins) {
        this.entityJoins = List.copyOf(entityJoins);
        return this;
    }

    /**
     * The place for keyset paging (ROADMAP D83): the rows after or before one row in the sort order.
     * Give either the row or the key values.
     *
     * <p>Example: {@code new Keyset(false, lastRow, null, false)} for {@code after(lastRow)}, and
     * {@code new Keyset(true, null, new Object[]{150.0, 42L}, false)} for {@code beforeKeys(150.0, 42L)}.
     *
     * @param before    {@code true} for the rows before the place, {@code false} for the rows after it
     * @param row       the row whose sort keys give the place, or {@code null} when {@code keys} is given
     * @param keys      the sort key values in key order (with the id tie-breaker), or {@code null} when {@code row}
     *                  is given
     * @param keepOrder {@code true} to keep the query order for {@code before}: the rows before the place are read
     *                  from the start (used by {@code first()}); {@code false} reads them from the place backwards
     */
    public record Keyset(boolean before, Object row, Object[] keys, boolean keepOrder) {
    }

    /** The keyset place, or null for no keyset paging. */
    private Keyset keyset;

    /**
     * Adds a keyset condition to the next select (ROADMAP D83). For {@code before}, the order is reversed in the HQL
     * (unless {@link Keyset#keepOrder()}); the caller reverses the rows again.
     *
     * <p>Example: with {@code orderBy(o -> asc(o.getPrice()))} and the place (150.0, 42), the condition is
     * {@code e0.price >= :p1 and (e0.price > :p1 or e0.id > :p2)}.
     *
     * @param keyset the place, or {@code null} for none
     * @return this renderer
     */
    public HqlRenderer withKeyset(Keyset keyset) {
        this.keyset = keyset;
        return this;
    }

    /**
     * Writes {@code from Entity e0}, the path joins of root 0, then each entity join with its condition and the path
     * joins of that root (a path join must come after the join of its root).
     */
    private StringBuilder fromClause(StringBuilder from, Class<?> root) {
        List<String> ons = entityJoins.isEmpty() ? List.of() : new ArrayList<>();
        boolean saved = leftJoins;
        leftJoins = true;               // a path in an ON condition must not drop rows of the main entity
        for (int k = 0; k < entityJoins.size(); k++) {
            JoinBound j = entityJoins.get(k);
            if (j.on() == null) {
                ons.add(null);
                continue;
            }
            captured = j.on().captured();
            onRoot = k + 1;
            Pred f = fold(j.on().pred());
            ons.add(f instanceof Pred.Bool b ? (b.value() ? "1=1" : "1=0") : pred(f));
        }
        onRoot = -1;
        leftJoins = saved;
        from.append(" from ").append(source != null ? source : model.entityName(root))
                .append(' ').append(aliasOf(mainRoot()));
        pathJoins(from, mainRoot());
        for (int k = 0; k < entityJoins.size(); k++) {
            JoinBound j = entityJoins.get(k);
            String table = j.source() != null ? j.source().render(this) : model.entityName(j.entity());
            if (ons.get(k) == null) {
                from.append(" cross join ").append(table).append(' ').append(aliasOf(k + 1));
            } else {
                from.append(j.left() ? " left join " : " join ").append(table).append(' ')
                        .append(aliasOf(k + 1)).append(" on ").append(ons.get(k));
            }
            pathJoins(from, k + 1);
        }
        return from;
    }

    private void pathJoins(StringBuilder from, int root) {
        joins.forEach((path, j) -> {
            if (j.root() == root || (root == mainRoot() && j.root() > entityJoins.size()))
                from.append(j.keyword()).append(path).append(' ').append(j.alias());
        });
    }

    /**
     * Creates a renderer for one query.
     *
     * @param model  entity information (entity names)
     * @param loader class loader used to compute host values
     */
    public HqlRenderer(EntityModel model, ClassLoader loader) {
        this(model, new HostEvaluator(loader), new LinkedHashMap<>(), "e", "j", new EvalMemo(), null);
    }

    /**
     * A renderer for a nested select that shares the parameters, computed values and trace of its parent statement.
     *
     * @param model      entity information
     * @param evaluator  computes host values
     * @param params     the parameters of the statement
     * @param rootPrefix alias prefix of root entities
     * @param joinPrefix alias prefix of joins
     * @param evaluated  the values computed so far in the statement
     * @param trace      the trace of the statement, or null to record nothing
     */
    private HqlRenderer(EntityModel model, HostEvaluator evaluator, Map<String, Object> params, String rootPrefix, String joinPrefix,
                        EvalMemo evaluated, RenderTrace trace) {
        this.model = model;
        this.evaluator = evaluator;
        this.params = params;
        this.rootPrefix = rootPrefix;
        this.joinPrefix = joinPrefix;
        this.evaluated = evaluated;
        this.trace = trace;
    }

    /**
     * Which rows an UPDATE/DELETE changes, besides its conditions.
     *
     * @param sorts the order for {@code limit} (the id is added as the last key, S9)
     * @param limit the most rows to change, or {@code null} for no limit
     * @param id    the id of the only row to change (the "one" protection), or {@code null}
     */
    public record DmlScope(List<SortBound> sorts, Integer limit, Object id) {
        /** Every row that matches. */
        public static final DmlScope ALL = new DmlScope(List.of(), null, null);
    }

    /**
     * One condition with the captured values of its lambda.
     *
     * @param pred     the normalized condition
     * @param captured the captured values of the lambda this condition came from
     * @param lambda   the class of that lambda when {@code pred} is the cached analysis of it, the same object on every
     *                 call; {@code null} when {@code pred} is made again for each call, so the query is not cached
     */
    public record Bound(Pred pred, Object[] captured, Class<?> lambda) {
        /**
         * Makes a condition that no lambda class stands for.
         *
         * <p>Example: {@code new Bound(join.on(), captured)} for a condition written for one call only.
         *
         * @param pred     the normalized condition
         * @param captured the captured values
         */
        public Bound(Pred pred, Object[] captured) {
            this(pred, captured, null);
        }
    }

    /**
     * The sort keys of one sort lambda, with the captured values of that lambda.
     * A {@code SortSpec} made of several lambdas gives one {@code SortBound} per lambda.
     *
     * @param items    the keys in order
     * @param captured the captured values of the sort lambda (used to read run-time directions)
     * @param reversed {@code true} to reverse every key (direction and NULL position), for {@code SortSpec.reversed()}
     * @param lambda   the class of the sort lambda when {@code items} is the cached analysis of it, the same object on
     *                 every call; {@code null} when the keys are made again for each call, so the query is not cached.
     *                 Keys without a lambda that are still the same objects on every call use {@link #kept}
     */
    public record SortBound(List<SortItem> items, Object[] captured, boolean reversed, Class<?> lambda) {
        /**
         * Makes sort keys that no lambda stands for, but that are kept and given again for the same sort on every call:
         * an outside sort by a property name ({@code SortSpec.ofPath}, a Spring {@code Sort}). The keys have no captured
         * values, so such a sort joins the shape of the query by the identity of its keys alone (ROADMAP D98, stage 2).
         *
         * <p>Example: {@code SortBound.kept(keptItems, false)}, where {@code keptItems} is the same list for every call
         * that sorts by {@code "price"} descending.
         *
         * @param items    the kept keys in order; the same list object on every call with the same sort
         * @param reversed {@code true} to reverse every key
         * @return the sort keys
         */
        public static SortBound kept(List<SortItem> items, boolean reversed) {
            return new SortBound(items, NO_CAPTURED, reversed, KeptKeys.class);
        }

        /**
         * Tells whether these keys were made by {@link #kept}.
         *
         * @return {@code true} for kept keys without a lambda
         */
        public boolean isKept() {
            return lambda == KeptKeys.class;
        }

        /**
         * Makes sort keys that no lambda class stands for.
         *
         * <p>Example: {@code new SortBound(List.of(item), new Object[0], false)} for a sort given as a property name.
         *
         * @param items    the keys in order
         * @param captured the captured values of the sort lambda
         * @param reversed {@code true} to reverse every key
         */
        public SortBound(List<SortItem> items, Object[] captured, boolean reversed) {
            this(items, captured, reversed, null);
        }

        /**
         * Makes sort keys that are not reversed and that no lambda class stands for.
         *
         * @param items    the keys in order
         * @param captured the captured values of the sort lambda
         */
        public SortBound(List<SortItem> items, Object[] captured) {
            this(items, captured, false);
        }

        /**
         * Returns the same keys in the opposite order direction.
         *
         * @return a copy with {@code reversed} flipped
         */
        public SortBound reverse() {
            return new SortBound(items, captured, !reversed, lambda);
        }
    }

    /** The captured values of kept sort keys: there are none. */
    private static final Object[] NO_CAPTURED = new Object[0];

    /** Marks sort keys made by {@link SortBound#kept}; it is never a lambda class, so it never anchors a shape. */
    private static final class KeptKeys {
        private KeptKeys() {
        }
    }

    /**
     * Renders {@code select e0 from Entity e0 [join ...] [where ...]}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java">SelectQueryTest</a>):
     * {@snippet class="org.lambdaql.query.SelectQueryTest" region="to-hql"}
     *
     * @param root   the main entity class
     * @param wheres the conditions; they are joined with AND
     * @return the HQL and its parameters
     * @throws LambdaAnalysisException if a host value cannot be computed or is not allowed (for example a null receiver)
     */
    public RenderedQuery select(Class<?> root, List<Bound> wheres) {
        return select(root, wheres, List.of(), false);
    }

    /**
     * Renders {@code select count(e0) from Entity e0 [join ...] [where ...]}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ResultQueryTest.java">ResultQueryTest</a>):
     * {@snippet class="org.lambdaql.query.ResultQueryTest" region="count"}
     *
     * @param root   the main entity class
     * @param wheres the conditions; they are joined with AND
     * @return the HQL and its parameters; the result is one {@code Long}
     */
    public RenderedQuery count(Class<?> root, List<Bound> wheres) {
        Shape shape = shape("count", root, wheres, List.of(), false, null, null, List.of(), false);
        RenderedQuery hit = replay(shape);
        if (hit != null) {
            // verify mode renders the call too and compares; the lambda is made only then
            return ShapeVerify.HQL_CACHE_VERIFY
                    ? verified(hit, () -> render(distinctRows ? "count(distinct e0)" : "count(e0)", root, wheres, List.of(), false, false))
                    : hit;
        }
        return keep(shape, render(distinctRows ? "count(distinct e0)" : "count(e0)", root, wheres, List.of(), false, false));
    }

    /**
     * Renders {@code select count(*) from Entity e0 [join ...] [where ...]}: every row, for {@code count(o -> o)}
     * (ROADMAP D69).
     *
     * @param root   the main entity class
     * @param wheres the conditions; they are joined with AND
     * @return the HQL and its parameters; the result is one {@code Long}
     */
    public RenderedQuery countAll(Class<?> root, List<Bound> wheres) {
        Shape shape = shape("countAll", root, wheres, List.of(), false, null, null, List.of(), false);
        RenderedQuery hit = replay(shape);
        if (hit != null) {
            // verify mode renders the call too and compares; the lambda is made only then
            return ShapeVerify.HQL_CACHE_VERIFY
                    ? verified(hit, () -> render("count(*)", root, wheres, List.of(), false, false))
                    : hit;
        }
        return keep(shape, render("count(*)", root, wheres, List.of(), false, false));
    }

    /**
     * Renders {@code select 1 from Entity e0 [join ...] [where ...]}; the caller reads at most one row.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ResultQueryTest.java">ResultQueryTest</a>):
     * {@snippet class="org.lambdaql.query.ResultQueryTest" region="exists"}
     *
     * @param root   the main entity class
     * @param wheres the conditions; they are joined with AND
     * @return the HQL and its parameters; the result rows are {@code Integer} 1
     */
    public RenderedQuery exists(Class<?> root, List<Bound> wheres) {
        Shape shape = shape("exists", root, wheres, List.of(), false, null, null, List.of(), false);
        RenderedQuery hit = replay(shape);
        if (hit != null) {
            // verify mode renders the call too and compares; the lambda is made only then
            return ShapeVerify.HQL_CACHE_VERIFY
                    ? verified(hit, () -> render("1", root, wheres, List.of(), false, false))
                    : hit;
        }
        return keep(shape, render("1", root, wheres, List.of(), false, false));
    }

    /**
     * Renders {@code select e0 from Entity e0 [join ...] [where ...] [order by ...]}.
     * Paging values are not part of the HQL; the caller passes them to Hibernate.
     * The to-one paths of {@link #withFetch} become fetch joins.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java">SortQueryTest</a>):
     * {@snippet class="org.lambdaql.query.SortQueryTest" region="sort-path"}
     *
     * @param root   the main entity class
     * @param wheres the conditions; they are joined with AND
     * @param sorts  the sort keys, one entry per sort lambda (empty for no sort)
     * @param paged  {@code true} if the query uses {@code limit} or {@code offset}; then the id is added as the last key
     *               when the keys do not contain it (S9)
     * @return the HQL and its parameters
     * @throws LambdaAnalysisException if a host value cannot be computed, or a run-time direction is null
     */
    public RenderedQuery select(Class<?> root, List<Bound> wheres, List<SortBound> sorts, boolean paged) {
        Shape shape = shape("select", root, wheres, sorts, paged, null, null, List.of(), false);
        RenderedQuery hit = replay(shape);
        if (hit != null) {
            // verify mode renders the call too and compares; the lambda is made only then
            return ShapeVerify.HQL_CACHE_VERIFY
                    ? verified(hit, () -> render((distinctRows ? "distinct " : "") + rootPrefix + "0", root, wheres, sorts, paged, true))
                    : hit;
        }
        return keep(shape, render((distinctRows ? "distinct " : "") + rootPrefix + "0", root, wheres, sorts, paged, true));
    }

    // ------------------------------------------------------------------ HQL shape cache

    /** Where the texts of earlier calls are kept by query shape, or null for no cache. */
    private ShapeCache shapeCache;

    /**
     * Uses the HQL shape cache: a call with the same query shape as an earlier call reuses its HQL text and makes only
     * the parameters again, when the captured values lead to the same decisions ({@link RenderTemplate}). The result is
     * the same as without the cache. Only {@link #select}, {@link #count}, {@link #countAll}, {@link #exists} and
     * {@link #values} use it, and only when every input comes from a cached lambda analysis (the {@code lambda} of
     * {@link Bound}, {@link SortBound} and {@link ValueBound}); keyset paging, derived tables, CTEs and inner queries are
     * always rendered.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/HqlShapeCacheTest.java">HqlShapeCacheTest</a>):
     * {@snippet class="org.lambdaql.query.HqlShapeCacheTest" region="shape-cache"}
     *
     * @param cache the cache, or {@code null} to render every call
     * @return this renderer
     */
    public HqlRenderer withShapeCache(ShapeCache cache) {
        this.shapeCache = cache;
        return this;
    }

    /**
     * The shape of one call that the cache can keep.
     *
     * @param key     the shape key
     * @param anchor  the class of the first lambda; the templates are kept under it
     * @param sources the captured values of the lambdas, in key order
     */
    private record Shape(ShapeKey key, Class<?> anchor, List<Object[]> sources) {
    }

    /**
     * Makes the shape of this call, or gives {@code null} when it is not cached: no cache, keyset paging, a derived
     * table or CTE (its text is made per call), an inner or nested query, an input that is not a cached lambda analysis
     * ({@code lambda == null}), lambdas of different class loaders, or no lambda at all. Kept sort keys
     * ({@link SortBound#kept}) join the key by identity; their empty captured array is a source but not a lambda.
     *
     * <p>The key holds the entry point, the main entity, the renderer settings, and the nodes of every input by identity
     * (ROADMAP HQL shape cache, spec 5.1). The captured values are the sources of the replay, in this order: the ON
     * conditions of the entity joins, the conditions, the selected values, the group keys, the having conditions, the
     * sort keys.
     */
    private Shape shape(String kind, Class<?> root, List<Bound> wheres, List<SortBound> sorts, boolean paged,
                        ValueBound select, ValueBound groupBy, List<Bound> havings, boolean distinct) {
        if (shapeCache == null || keyset != null || source != null || !aliases.isEmpty() || statementOwner != null
                || parent != null || trace != null || handedOver) return null;
        List<Object[]> sources = new ArrayList<>(4);
        List<Class<?>> lambdas = new ArrayList<>(4);
        ShapeKey.Builder k = ShapeKey.builder(kind, root).value(rootPrefix).value(distinctRows).value(fetches)
                .value(selectFetches).value(entityJoins.size());
        for (JoinBound j : entityJoins) {
            if (j.source() != null) return null;            // a derived table or CTE join is written per call
            k.value(j.entity()).value(j.left());
            if (j.on() == null) {
                k.value(null);                              // cross join
                continue;
            }
            if (!input(j.on().lambda(), j.on().captured(), lambdas, sources)) return null;
            k.node(j.on().pred());
        }
        k.value(wheres.size());
        for (Bound b : wheres) {
            if (!input(b.lambda(), b.captured(), lambdas, sources)) return null;
            k.node(b.pred());
        }
        for (ValueBound v : java.util.Arrays.asList(select, groupBy)) {
            if (v == null) {
                k.value(null);
                continue;
            }
            if (!input(v.lambda(), v.captured(), lambdas, sources)) return null;
            k.value(v.exprs().size());
            for (Expr e : v.exprs()) k.node(e);
        }
        k.value(havings.size());
        for (Bound h : havings) {
            if (!input(h.lambda(), h.captured(), lambdas, sources)) return null;
            k.node(h.pred());
        }
        k.value(sorts.size());
        for (SortBound sort : sorts) {
            // kept keys have no lambda and no captured values; their empty array is still a source, because the
            // direction constant of a key is read through it
            if (sort.isKept()) sources.add(sort.captured());
            else if (!input(sort.lambda(), sort.captured(), lambdas, sources)) return null;
            k.value(sort.reversed()).value(sort.items().size());
            for (SortItem item : sort.items()) k.node(item);
        }
        k.value(paged).value(distinct);
        if (lambdas.isEmpty() || !ShapeKey.sameLoader(lambdas)) return null;
        // two inputs with the same captured values (the same lambda object) read them once: the key tells which
        List<Integer> same = null;
        for (int i = 1; i < sources.size(); i++) {
            for (int j = 0; j < i; j++) {
                if (sources.get(j) == sources.get(i)) {
                    if (same == null) {
                        same = new ArrayList<>();
                        for (int n = 0; n < sources.size(); n++) same.add(n);
                    }
                    same.set(i, same.get(j));
                    break;
                }
            }
        }
        if (same != null) k.value(same);
        return new Shape(k.build(), lambdas.get(0), sources);
    }

    /** Adds one input to the shape; {@code false} when it is not a cached lambda analysis. */
    private static boolean input(Class<?> lambda, Object[] captured, List<Class<?>> lambdas, List<Object[]> sources) {
        if (lambda == null) return false;
        lambdas.add(lambda);
        sources.add(captured);
        return true;
    }

    /**
     * Replays the kept templates of a shape, the oldest first. The first one whose decisions all agree gives the
     * result. When none fits, this call is rendered and recorded: the trace is attached here, before any inner
     * renderer is made, so the reads of subqueries are recorded too.
     *
     * <p>The call is rendered without a trace (not recorded) when its template could not be kept anyway: the shape
     * already has {@link ShapeCache#MAX_TEMPLATES} templates, or it has none and the anchor class already has
     * {@link ShapeCache#MAX_SHAPES} shapes ({@link ShapeCache#hasRoom}). Such a call skips the recording
     * and does the same work as a call without the cache, besides the lookup of the shape.
     *
     * <p>In verify mode ({@link ShapeVerify}) the error of a replay is not thrown here: it is kept in
     * {@link #replayError}, and {@link ShapeVerify#THREW} is returned, so that the entry point can render the call and
     * compare the two errors ({@link #verified}).
     *
     * @param shape the shape, or null when this call is not cached
     * @return the query from a template, {@link ShapeVerify#THREW} in verify mode when the replay threw, or
     *         {@code null} to render
     * @throws RuntimeException the error of a captured value, as rendering would throw it (not in verify mode)
     */
    private RenderedQuery replay(Shape shape) {
        if (shape == null) return null;
        List<RenderTemplate> kept = shapeCache.templates(shape.anchor(), shape.key());
        for (RenderTemplate t : kept) {
            Map<String, Object> parameters;
            try {
                parameters = t.replay(shape.sources(), evaluated, evaluator);
            } catch (RuntimeException e) {
                if (!ShapeVerify.HQL_CACHE_VERIFY) throw e;
                quiet = true;                               // the entry point renders again to compare the errors
                readFailed = true;                          // the value that failed is not in the memo
                replayError = e;
                return ShapeVerify.THREW;
            }
            if (parameters != null) {
                shapeCache.hit();
                if (ShapeVerify.HQL_CACHE_VERIFY) {
                    quiet = true;                           // the entry point renders again to check; keep it silent
                } else {
                    handedOver = true;                      // one renderer gives one statement, as handOver()
                }
                return new RenderedQuery(t.hql(), parameters);
            }
        }
        shapeCache.miss();
        boolean room = kept.isEmpty() ? shapeCache.hasRoom(shape.anchor()) : kept.size() < ShapeCache.MAX_TEMPLATES;
        if (room) trace = new RenderTrace(shape.sources());   // no trace: keep() gives the rendering as it is
        return null;
    }

    /**
     * Checks a hit in verify mode ({@link ShapeVerify}): a query from a template is compared with the rendering
     * ({@link ShapeVerify#verifyHit}), and a replay that threw is compared with the error of the rendering
     * ({@link ShapeVerify#verifyError}).
     *
     * <p>Example: {@code verified(hit, () -> render("1", root, wheres, List.of(), false, false))} in {@link #exists}.
     *
     * @param hit  the result of {@link #replay(Shape)}: a query, or {@link ShapeVerify#THREW}
     * @param slow renders the same call without the cache
     * @return {@code hit} when it is a query
     * @throws RuntimeException the error of the replay, when the rendering throws the same error
     * @throws AssertionError   when the template and the rendering do not agree
     */
    private RenderedQuery verified(RenderedQuery hit, Supplier<RenderedQuery> slow) {
        if (hit != ShapeVerify.THREW) return ShapeVerify.verifyHit(hit, slow);
        RuntimeException error = replayError;
        replayError = null;
        return ShapeVerify.verifyError(error, slow);
    }

    /**
     * Keeps the rendering of a call as a template, unless a captured value went into the text (the trace is poisoned)
     * or the recorded binds do not give exactly the parameters of the rendering.
     *
     * <p>In verify mode ({@link ShapeVerify}) it also checks the new template: it is replayed at once with the same
     * captured values, without log messages and without computing a captured value again (the values come from
     * {@link #evaluated}). A hit is checked by {@link ShapeVerify#verifyHit} instead.
     *
     * @param shape the shape, or null when this call is not cached
     * @param q     the rendered query
     * @return {@code q}
     * @throws AssertionError in verify mode, when the template gives another query than the rendering
     */
    private RenderedQuery keep(Shape shape, RenderedQuery q) {
        if (shape == null || trace == null || trace.poisoned() || !ctes.isEmpty()) return q;
        List<RenderStep> steps = RenderTemplate.settle(trace.steps(), new ArrayList<>(q.parameters().keySet()));
        if (steps == null) return q;
        RenderTemplate t = new RenderTemplate(q.hql(), steps, trace.slots());
        shapeCache.add(shape.anchor(), shape.key(), t);
        if (ShapeVerify.HQL_CACHE_VERIFY) {
            Map<String, Object> parameters;
            try {
                parameters = t.replay(shape.sources(), evaluated, evaluator, true);
            } catch (RuntimeException e) {
                throw new AssertionError("HQL shape cache: the new template throws where the rendering did not\n"
                        + "  rendered HQL:        " + q.hql() + "\n"
                        + "  rendered parameters: " + q.parameters(), e);
            }
            ShapeVerify.check(q, parameters == null ? null : new RenderedQuery(t.hql(), parameters));
        }
        return q;
    }

    /**
     * Renders one select.
     *
     * @param fetch {@code true} for the entity select, which writes the fetch joins ({@link #withFetch}); count and
     *              exists give {@code false}
     */
    private RenderedQuery render(String select, Class<?> root, List<Bound> wheres, List<SortBound> sorts, boolean paged,
                                 boolean fetch) {
        mainRootClass = root;
        List<String> parts = whereParts(wheres);
        List<OrderKey> keys = orderKeys(root, sorts, paged || keyset != null);
        addKeyset(keys, parts);
        if (fetch) addFetchJoins();
        List<String> orders = orderTexts(keys);
        StringBuilder hql = fromClause(new StringBuilder(128).append("select ").append(select), root);
        appendJoined(hql, " where ", " and ", parts);
        appendJoined(hql, " order by ", ", ", orders);
        return finish(hql);
    }

    /**
     * Renders {@code select count(*) ...}: for a derived table or CTE, where the row has no entity to count.
     *
     * @param root   the row type
     * @param wheres the conditions
     * @return the HQL and its parameters; the result is one {@code Long}
     */
    public RenderedQuery countRows(Class<?> root, List<Bound> wheres) {
        return render("count(*)", root, wheres, List.of(), false, false);
    }

    /**
     * Folds and renders the conditions (joined later with AND). Also decides the join kinds (D36).
     *
     * @param wheres the conditions
     * @return the parts; {@code ["1=0"]} if a condition is always false; empty if there is no condition
     */
    private List<String> whereParts(List<Bound> wheres) {
        List<Pred> folded = new ArrayList<>();
        Pred all = Pred.Bool.TRUE;
        for (Bound b : wheres) {
            captured = b.captured();
            Pred f = fold(b.pred());
            folded.add(f);
            all = Pred.and(all, f);
        }
        // D54 (revised 2026-11-23): one rule for Java and Kotlin. An association step is an inner join unless a row
        // without the association can make the whole condition true; a comparison through a step written with !!,
        // without a mark or in Java counts only for rows that have the association (it gets "is not null" when it
        // could be true on NULL columns). See JoinPlanner.plan.
        JoinPlanner.WherePlan plan = JoinPlanner.plan(all, (c, i) -> requiredStep(c, i) && !nullableRoot(c.root()));
        whereLeftJoins = plan.lefts();
        for (int i = 0; i < folded.size(); i++) folded.set(i, JoinPlanner.guard(folded.get(i), plan));
        List<String> parts = new ArrayList<>();
        if (all instanceof Pred.Bool b) {
            if (!b.value()) parts.add("1=0");
            return parts;
        }
        for (int i = 0; i < wheres.size(); i++) {
            captured = wheres.get(i).captured();
            Pred f = folded.get(i);
            if (f instanceof Pred.Bool) continue;                  // TRUE here (a FALSE makes "all" FALSE)
            String s = pred(f);
            parts.add(wheres.size() > 1 && isComposite(f) ? "(" + s + ")" : s);
        }
        return parts;
    }

    // ------------------------------------------------------------------ DML (ROADMAP M10)

    /**
     * The assignments of one assignment lambda, with the captured values of that lambda.
     *
     * @param items    the assignments in order
     * @param captured the captured values (for {@code values(list, ...)}, the list element is added at the end)
     */
    public record AssignBound(List<Assignment> items, Object[] captured) {
    }

    /**
     * Renders {@code update [versioned] Entity e0 set ... [where ...]}.
     * <p>
     * Association paths become correlated scalar subqueries ({@code (select s1.name from Customer s1 where s1.id = fk(e0.customer))}),
     * so the statement uses only its own table (ROADMAP U9; MariaDB cannot read the target table in a subquery).
     * In the condition, a path that an inner join would use (D36) also gets {@code e0.customer.id is not null},
     * so the rows are the same as {@code qb.from(...).where(same lambda)}.
     * An entity with {@code @Version} gets {@code update versioned}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java">DmlQueryTest</a>):
     * {@snippet class="org.lambdaql.query.DmlQueryTest" region="update"}
     *
     * @param root   the entity class
     * @param sets   the assignments of every {@code set()} call
     * @param wheres the conditions ({@code all()} gives none)
     * @return the HQL and its parameters
     * @throws LambdaAnalysisException if a captured value cannot be used (for example null for a column that is never NULL)
     */
    public RenderedQuery update(Class<?> root, List<AssignBound> sets, List<Bound> wheres) {
        return update(root, sets, wheres, DmlScope.ALL);
    }

    /**
     * Renders an UPDATE that changes only some of the matching rows.
     * <ul>
     *   <li>With a limit: {@code where e0.id in (select t.id from (select x0.id as id from Entity x0 ... order by ... limit n) t)}.
     *       The nested select uses the select rules (joins, D36), so the rows are the first {@code n} rows of
     *       {@code qb.from(X).where(same).orderBy(same)}. The derived table {@code t} is needed by MariaDB, which cannot
     *       read the target table or use {@code limit} directly in an {@code in} subquery (measured on all three databases).</li>
     *   <li>With an id: {@code where e0.id = :p and (the conditions)}: exactly that row, if it still matches.</li>
     * </ul>
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java">DmlQueryTest</a>):
     * {@snippet class="org.lambdaql.query.DmlQueryTest" region="update-limit"}
     *
     * @param root   the entity class
     * @param sets   the assignments
     * @param wheres the conditions
     * @param scope  the limit or the single id
     * @return the HQL and its parameters
     */
    public RenderedQuery update(Class<?> root, List<AssignBound> sets, List<Bound> wheres, DmlScope scope) {
        dmlRoot = root;
        updateRoot = root;
        List<String> parts = new ArrayList<>();
        for (AssignBound b : sets) {
            captured = b.captured();
            for (Assignment a : b.items()) parts.add(target(a.target(), "e0.") + " = " + assignValue(a));
        }
        String where = scopedWhere(root, wheres, scope);
        StringBuilder hql = new StringBuilder("update ").append(model.versioned(root) ? "versioned " : "")
                .append(model.entityName(root)).append(" e0 set ").append(String.join(", ", parts));
        if (!where.isEmpty()) hql.append(" where ").append(where);
        return new RenderedQuery(hql.toString(), handOver());
    }

    /**
     * Renders {@code delete from Entity e0 [where ...]}, with the same path rules as {@link #update}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java">DmlQueryTest</a>):
     * {@snippet class="org.lambdaql.query.DmlQueryTest" region="delete"}
     *
     * @param root   the entity class
     * @param wheres the conditions ({@code all()} gives none)
     * @return the HQL and its parameters
     */
    public RenderedQuery delete(Class<?> root, List<Bound> wheres) {
        return delete(root, wheres, DmlScope.ALL);
    }

    /**
     * Renders a DELETE that removes only some of the matching rows (see {@link #update(Class, List, List, DmlScope)}).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java">DmlQueryTest</a>):
     * {@snippet class="org.lambdaql.query.DmlQueryTest" region="delete-limit"}
     *
     * @param root   the entity class
     * @param wheres the conditions
     * @param scope  the limit or the single id
     * @return the HQL and its parameters
     */
    public RenderedQuery delete(Class<?> root, List<Bound> wheres, DmlScope scope) {
        dmlRoot = root;
        String where = scopedWhere(root, wheres, scope);
        String entity = model.entityName(root);
        String id = model.idName(root).orElse(null);
        if (!where.isEmpty() && scope.limit() == null && id != null && readsTarget(root)) {
            // U17: MariaDB cannot delete from a table that a subquery reads (error 1093). The matching ids are read
            // through a derived table first, the same rows as the plain form on every database.
            String hql = "delete from " + entity + " d0 where d0." + id + " in (select t.id from (select e0." + id
                    + " as id from " + entity + " e0 where " + where + ") t)";
            return new RenderedQuery(hql, handOver());
        }
        String hql = "delete from " + entity + " e0" + (where.isEmpty() ? "" : " where " + where);
        return new RenderedQuery(hql, handOver());
    }

    /**
     * Renders {@code select e0.id from Entity e0 ... where ...}: the ids of the matching rows,
     * read first by the "one" protection (at most 2 are read).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java">DmlQueryTest</a>):
     * {@snippet class="org.lambdaql.query.DmlQueryTest" region="execute-one"}
     *
     * @param root   the entity class
     * @param wheres the conditions
     * @return the HQL and its parameters
     * @throws LambdaAnalysisException if the entity has a composite id
     */
    public RenderedQuery ids(Class<?> root, List<Bound> wheres) {
        return render(rootPrefix + "0." + idOf(root), root, wheres, List.of(), false, false);
    }

    private String idOf(Class<?> root) {
        return model.idName(root).orElseThrow(() -> LqlMessage.COMPOSITE_KEY_LIMIT.exception(root.getName()));
    }

    /** Checks if a subquery of this statement reads the target entity or an entity of the same hierarchy (U17). */
    private boolean readsTarget(Class<?> root) {
        for (Class<?> c : subqueryReads) {
            if (c != null && (c.isAssignableFrom(root) || root.isAssignableFrom(c))) return true;
        }
        return false;
    }

    /**
     * U22: tells whether the subquery reads the target entity of the UPDATE being rendered (or an entity of the same
     * hierarchy), in its own FROM or its joins.
     *
     * @param q the subquery
     * @return {@code true} when the statement is an UPDATE and the subquery reads its target
     */
    private boolean readsUpdateTarget(Expr.Subquery q) {
        HqlRenderer top = this;
        while (top.parent != null) top = top.parent;
        Class<?> target = top.updateRoot;
        if (target == null) return false;
        List<Class<?>> read = new ArrayList<>();
        read.add(q.entity());
        q.joins().forEach(j -> read.add(j.entity()));
        for (Class<?> c : read) {
            if (c != null && (c.isAssignableFrom(target) || target.isAssignableFrom(c))) return true;
        }
        return false;
    }

    /** Records an entity read by a subquery on the top renderer (U17). */
    private void noteRead(Class<?> entity) {
        HqlRenderer top = this;
        while (top.parent != null) top = top.parent;
        if (top.subqueryReads.isEmpty()) top.subqueryReads = new java.util.HashSet<>();
        top.subqueryReads.add(entity);
    }

    /** The class reached after the association step {@code i} of a column path. */
    private Class<?> stepClass(Class<?> owner, List<String> names, int i) {
        Class<?> t = owner;
        for (int j = 0; j <= i && t != null; j++) {
            Class<?> from = t;
            t = model.property(from, names.get(j)).map(EntityModel.Property::javaType).orElse(null);
        }
        return t;
    }

    private String scopedWhere(Class<?> root, List<Bound> wheres, DmlScope scope) {
        if (scope.limit() != null) {
            HqlRenderer inner = new HqlRenderer(model, evaluator, params, "x", "k", evaluated, trace);
            inner.quiet = quiet;
            inner.readFailed = readFailed;
            String id = idOf(root);
            String nested = inner.render("x0." + id + " as id", root, wheres, scope.sorts(), true, false).hql() + " limit " + scope.limit();
            return "e0." + id + " in (select t.id from (" + nested + ") t)";
        }
        String where = dmlWhere(wheres);
        if (scope.id() == null) return where;
        poison();                                         // the id is not a captured value: DML is not replayed
        String byId = "e0." + idOf(root) + " = " + bindRaw(scope.id());
        return where.isEmpty() ? byId : byId + " and " + bracketOr(where);
    }

    /**
     * Renders {@code insert into Entity (a, b) values (...), (...)}: one row per entry.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java">DmlQueryTest</a>):
     * {@snippet class="org.lambdaql.query.DmlQueryTest" region="insert"}
     *
     * @param root the entity class
     * @param rows the rows; every row has the same target columns
     * @return the HQL and its parameters
     */
    public RenderedQuery insertValues(Class<?> root, List<AssignBound> rows) {
        List<String> tuples = new ArrayList<>();
        for (AssignBound row : rows) tuples.add("(" + rowValues(row) + ")");
        String hql = "insert into " + model.entityName(root) + " (" + targetList(rows.get(0)) + ") values " + String.join(", ", tuples);
        return new RenderedQuery(hql, handOver());
    }

    /**
     * Renders an upsert of one row: {@code insert into Entity e0 (...) values (...) on conflict(key) do update set ...}
     * (ROADMAP D40). Hibernate turns it into {@code merge} (H2, Oracle) or {@code on duplicate key update} (MariaDB).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java">DmlQueryTest</a>):
     * {@snippet class="org.lambdaql.query.DmlQueryTest" region="upsert"}
     *
     * @param root    the entity class
     * @param row     the inserted row
     * @param key     the conflict key column
     * @param updates the update on conflict; {@code null} means "the inserted values of every column except the key"
     * @return the HQL and its parameters
     * @throws LambdaAnalysisException if the row does not assign the key
     */
    public RenderedQuery upsert(Class<?> root, AssignBound row, Expr.Column key, AssignBound updates) {
        String keyName = String.join(".", key.path());
        requireKey(row, key);
        List<String> sets = new ArrayList<>();
        if (updates == null) {
            for (Assignment a : row.items()) {
                if (a.target().path().equals(key.path())) continue;
                String name = String.join(".", a.target().path());
                sets.add(name + " = excluded." + name);
            }
            if (sets.isEmpty()) return insertIgnore(root, row, key);        // only the key: nothing to update
        }
        String values = rowValues(row);
        if (updates != null) {
            dmlRoot = root;
            captured = updates.captured();
            for (Assignment a : updates.items()) sets.add(target(a.target(), "") + " = " + assignValue(a));
        }
        String version = versionStep(root);
        if (version != null) sets.add(version);
        String hql = "insert into " + model.entityName(root) + " e0 (" + targetList(row) + ") values (" + values + ")"
                + " on conflict(" + keyName + ") do update set " + String.join(", ", sets);
        return new RenderedQuery(hql, handOver());
    }

    /**
     * The version change of the update part of an upsert, like {@code update versioned}: {@code version = e0.version + 1},
     * or the time now for a time version. So another session with the old version gets an optimistic lock error.
     *
     * @param root the entity class
     * @return the assignment, or {@code null} without {@code @Version} (a lambda cannot assign the version itself, U15)
     */
    private String versionStep(Class<?> root) {
        String name = model.versionName(root).orElse(null);
        if (name == null) return null;
        Class<?> type = model.property(root, name).map(EntityModel.Property::javaType).orElse(null);
        if (HostEvaluator.integral(type)) return name + " = e0." + name + " + 1";
        Object now = type == java.time.Instant.class ? java.time.Instant.now()
                : type == java.time.LocalDateTime.class ? java.time.LocalDateTime.now()
                : type == java.sql.Timestamp.class ? new java.sql.Timestamp(System.currentTimeMillis())
                : type == java.util.Date.class ? new java.util.Date() : null;
        if (now == null) return null;
        poison();                                         // the time now is not a captured value: not replayed
        return name + " = " + bindRaw(now);
    }

    /**
     * Renders "insert unless the key exists" for one row (ROADMAP D40):
     * {@code insert into Entity (...) select ... where not exists (select 1 from Entity x where x.key = ...)}.
     * Hibernate's {@code on conflict do nothing} becomes a plain insert on H2 and Oracle (measured), so lambdaQL
     * writes this form itself. It is not atomic: two sessions inserting the same key at the same time can still
     * get a duplicate key error.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java">DmlQueryTest</a>):
     * {@snippet class="org.lambdaql.query.DmlQueryTest" region="insert-ignore"}
     *
     * @param root the entity class
     * @param row  the inserted row
     * @param key  the key column
     * @return the HQL and its parameters
     */
    public RenderedQuery insertIgnore(Class<?> root, AssignBound row, Expr.Column key) {
        Assignment k = requireKey(row, key);
        String values = rowValues(row);
        captured = row.captured();
        String keyValue = assignValue(k);
        String entity = model.entityName(root);
        String hql = "insert into " + entity + " (" + targetList(row) + ") select " + values
                + " where not exists (select 1 from " + entity + " x where x." + String.join(".", key.path()) + " = " + keyValue + ")";
        return new RenderedQuery(hql, handOver());
    }

    /**
     * Renders {@code insert into Target (a, b) select e0.x, j1.y from Source e0 left join ... where ...}.
     * Paths in the select list use explicit left joins, so source rows without the association stay (ROADMAP U10).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java">DmlQueryTest</a>):
     * {@snippet class="org.lambdaql.query.DmlQueryTest" region="insert-select"}
     *
     * @param target  the target entity class
     * @param source  the source entity class
     * @param assigns target columns and values; the values use the source as root 0
     * @param wheres  conditions on the source
     * @return the HQL and its parameters
     */
    public RenderedQuery insertSelect(Class<?> target, Class<?> source, AssignBound assigns, List<Bound> wheres) {
        return insertSelect(target, source, assigns, wheres, null, List.of());
    }

    /**
     * Renders INSERT ... SELECT with group keys and having conditions (ROADMAP M9):
     * {@code insert into Summary (customerId, total) select e0.customer.id, sum(e0.price) from Order e0 group by e0.customer.id}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ProjectionTest.java">ProjectionTest</a>):
     * {@snippet class="org.lambdaql.query.ProjectionTest" region="insert-group"}
     *
     * @param target  the target entity class
     * @param source  the source entity class
     * @param assigns target columns and values; the values use the source as root 0
     * @param wheres  conditions on the source
     * @param groupBy the group keys, or null
     * @param havings conditions on the groups
     * @return the HQL and its parameters
     */
    public RenderedQuery insertSelect(Class<?> target, Class<?> source, AssignBound assigns, List<Bound> wheres,
                                      ValueBound groupBy, List<Bound> havings) {
        List<String> parts = whereParts(wheres);
        captured = assigns.captured();
        leftJoins = true;
        List<String> select = new ArrayList<>();
        for (Assignment a : assigns.items()) select.add(value(a.value(), a.target().javaType()));
        List<String> keys = groupKeys(groupBy);
        List<String> having = havingParts(havings);
        leftJoins = false;
        StringBuilder hql = new StringBuilder("insert into ").append(model.entityName(target)).append(" (")
                .append(targetList(assigns)).append(") select ").append(String.join(", ", select))
                .append(" from ").append(model.entityName(source)).append(" e0");
        joins.forEach((path, j) -> hql.append(j.left() ? " left join " : " join ").append(path).append(' ').append(j.alias()));
        if (!parts.isEmpty()) hql.append(" where ").append(String.join(" and ", parts));
        if (!keys.isEmpty()) hql.append(" group by ").append(String.join(", ", keys));
        if (!having.isEmpty()) hql.append(" having ").append(String.join(" and ", having));
        return new RenderedQuery(hql.toString(), handOver());
    }

    private List<String> groupKeys(ValueBound groupBy) {
        List<String> keys = new ArrayList<>();
        if (groupBy == null) return keys;
        captured = groupBy.captured();
        for (Expr e : groupBy.exprs()) keys.add(value(e, null));
        return keys;
    }

    private List<String> havingParts(List<Bound> havings) {
        List<String> having = new ArrayList<>();
        for (Bound h : havings) {
            captured = h.captured();
            Pred f = fold(h.pred());
            if (f instanceof Pred.Bool b) {
                if (!b.value()) having.add("1=0");
                continue;
            }
            String x = pred(f);
            having.add(havings.size() > 1 && isComposite(f) ? "(" + x + ")" : x);
        }
        return having;
    }

    private Assignment requireKey(AssignBound row, Expr.Column key) {
        for (Assignment a : row.items()) {
            if (a.target().path().equals(key.path())) return a;
        }
        throw LqlMessage.CONFLICT_KEY_MISSING.exception(String.join(".", key.path()));
    }

    private String targetList(AssignBound row) {
        List<String> names = new ArrayList<>();
        for (Assignment a : row.items()) names.add(String.join(".", a.target().path()));
        return String.join(", ", names);
    }

    private String rowValues(AssignBound row) {
        captured = row.captured();
        List<String> values = new ArrayList<>();
        for (Assignment a : row.items()) values.add(assignValue(a));
        return String.join(", ", values);
    }

    private String target(Expr.Column c, String alias) {
        return alias + String.join(".", c.path());
    }

    /**
     * Renders the value of an assignment. A captured null becomes {@code null}
     * (an error for a column that is never NULL, U6); a captured entity for an association is bound as is
     * (Hibernate uses its id, U11).
     */
    private String assignValue(Assignment a) {
        Expr v = a.value();
        if (v instanceof Expr.Const c && c.isNull()) return "null";
        if (isHostLike(v) && !(v instanceof Expr.Const)) {
            Object x = readPoisoned(v);                   // DML is not replayed (shape cache stage 1)
            if (x == null) {
                if (a.target().nonNull()) {
                    throw LqlMessage.ASSIGN_NULL_NOT_NULL.exception(String.join(".", a.target().path()));
                }
                return "null";
            }
            boolean association = a.target().association().get(a.target().association().size() - 1);
            return association ? bindRaw(x) : bindUntraced(x, a.target().javaType());
        }
        return value(v, a.target().javaType());
    }

    /**
     * Renders the condition of UPDATE/DELETE: association paths become subqueries, and inner-join paths get
     * a NOT NULL check of their foreign key.
     */
    private String dmlWhere(List<Bound> wheres) {
        collectGuards = true;
        List<String> parts = whereParts(wheres);
        collectGuards = false;
        if (parts.equals(List.of("1=0"))) return "1=0";
        int conditions = parts.size();
        for (Map.Entry<String, Expr.Column> g : dmlGuards.entrySet()) {
            if (!whereLeftJoins.contains(g.getKey())) parts.add(path(g.getValue()) + " is not null");
        }
        // joined with "and": a condition with a top-level "or" needs brackets now
        if (parts.size() > conditions) parts.replaceAll(HqlRenderer::bracketOr);
        return String.join(" and ", parts);
    }

    /**
     * Renders a column that goes through an association as a correlated scalar subquery (UPDATE/DELETE only).
     *
     * @param c   the column
     * @param hop index of the first association that needs a join
     * @return for example {@code (select s1.name from Customer s1 where s1.id = fk(e0.customer))}
     */
    private String subqueryPath(Expr.Column c, int hop) {
        List<String> names = c.path();
        Class<?> owner = dmlRoot;
        for (int i = 0; i <= hop; i++) owner = model.property(owner, names.get(i)).orElseThrow().javaType();
        String id = model.idName(owner).orElseThrow(() -> LqlMessage.COMPOSITE_KEY_DML_PATH.exception());
        String alias = "s" + (++subqueries);
        List<String> prefix = names.subList(0, hop + 1);
        // fk(...) reads the foreign key column of the outer row. The plain form "e0.customer.id" makes Hibernate 7
        // add an unused join to the subquery on MariaDB ("from customers c1_0, customers c2_0"), which multiplies the
        // rows (measured with Hibernate 7.4 on H2, MariaDB and Oracle; the SQL is the same on H2 and Oracle).
        String fk = "fk(e" + c.root() + "." + String.join(".", prefix) + ")";
        if (collectGuards) {
            List<String> fkPath = new ArrayList<>(prefix);
            fkPath.add(id);
            List<Boolean> fkAssoc = new ArrayList<>(c.association().subList(0, hop + 1));
            fkAssoc.add(false);
            if (dmlGuards.isEmpty()) dmlGuards = new LinkedHashMap<>();
            dmlGuards.putIfAbsent(JoinPlanner.key(c.root(), prefix),
                    new Expr.Column(c.root(), fkPath, fkAssoc, Object.class, false, true));
        }
        noteRead(owner);
        StringBuilder from = new StringBuilder(model.entityName(owner)).append(' ').append(alias);
        String expr = alias;
        for (int i = hop + 1; i < names.size(); i++) {
            boolean last = i == names.size() - 1;
            boolean fkOnly = c.idPath() && i == names.size() - 2;
            if (!last && c.association().get(i) && !fkOnly) {
                String inner = "s" + (++subqueries);
                noteRead(stepClass(dmlRoot, names, i));
                from.append(" left join ").append(expr).append('.').append(names.get(i)).append(' ').append(inner);
                expr = inner;
            } else {
                expr = expr + "." + names.get(i);
            }
        }
        return "(select " + expr + " from " + from + " where " + alias + "." + id + " = " + fk + ")";
    }

    // ------------------------------------------------------------------ projection (ROADMAP M9)

    /**
     * Values from one lambda (select values or group keys), with the captured values of that lambda.
     *
     * @param exprs    the normalized values
     * @param captured the captured values of the lambda
     * @param lambda   the class of that lambda when {@code exprs} is the cached analysis of it, the same list on every
     *                 call; {@code null} when the values are made again for each call, so the query is not cached
     */
    public record ValueBound(List<Expr> exprs, Object[] captured, Class<?> lambda) {
        /**
         * Makes values that no lambda class stands for.
         *
         * <p>Example: {@code new ValueBound(castColumns, captured)} for columns that got a cast.
         *
         * @param exprs    the normalized values
         * @param captured the captured values
         */
        public ValueBound(List<Expr> exprs, Object[] captured) {
            this(exprs, captured, null);
        }
    }

    /**
     * Renders {@code select [distinct] a, b from Entity e0 [joins] [where] [group by] [having] [order by]} (ROADMAP M9).
     * Paths in select, group by and having use left joins (rule J1), so rows without the association stay.
     * The id tie-breaker for paging (S9) is added only without grouping and distinct. The paths of
     * {@link #withSelectFetch} become fetch joins on the selected entities (D87 6.4).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ProjectionTest.java">ProjectionTest</a>):
     * {@snippet class="org.lambdaql.query.ProjectionTest" region="group-by"}
     *
     * @param root     the entity class
     * @param wheres   the conditions
     * @param select   the selected values
     * @param groupBy  the group keys, or null
     * @param havings  the having conditions
     * @param sorts    the order
     * @param distinct {@code true} for {@code select distinct}
     * @param paged    {@code true} when the query uses limit or offset
     * @return the HQL and its parameters
     * @throws LambdaAnalysisException if {@code distinct} sorts by a value that is not selected (rule J7)
     */
    public RenderedQuery values(Class<?> root, List<Bound> wheres, ValueBound select, ValueBound groupBy, List<Bound> havings,
                                List<SortBound> sorts, boolean distinct, boolean paged) {
        Shape shape = shape("values", root, wheres, sorts, paged, select, groupBy, havings, distinct);
        RenderedQuery hit = replay(shape);
        if (hit != null) {
            // verify mode renders the call too and compares; the lambda is made only then
            return ShapeVerify.HQL_CACHE_VERIFY
                    ? verified(hit, () -> renderValues(root, wheres, select, groupBy, havings, sorts, distinct, paged))
                    : hit;
        }
        return keep(shape, renderValues(root, wheres, select, groupBy, havings, sorts, distinct, paged));
    }

    /** Renders {@link #values} without the shape cache. */
    private RenderedQuery renderValues(Class<?> root, List<Bound> wheres, ValueBound select, ValueBound groupBy,
                                       List<Bound> havings, List<SortBound> sorts, boolean distinct, boolean paged) {
        mainRootClass = root;
        List<String> parts = whereParts(wheres);
        leftJoins = true;
        captured = select.captured();
        List<String> cols = new ArrayList<>();
        for (int i = 0; i < select.exprs().size(); i++) {
            Expr e = select.exprs().get(i);
            int column = i;
            // a selected path with a fetch past it is written as an alias after the other joins (D87 6.4)
            boolean later = e instanceof Expr.Column && !selectFetches.isEmpty()
                    && selectFetches.stream().anyMatch(f -> f.column() == column);
            // a selected association (an entity) is a left join alias, so rows without it stay (J1, D90)
            cols.add(later ? null : e instanceof Expr.Column c && selectsEntity(c) ? selectedAlias(c) : value(e, null));
        }
        List<String> keys = groupKeys(groupBy);
        List<String> having = havingParts(havings);
        leftJoins = false;
        boolean grouped = groupBy != null || select.exprs().stream().anyMatch(e -> e instanceof Expr.Aggregate);
        List<OrderKey> orderKeys = orderKeys(root, sorts, (paged || keyset != null) && !grouped && !distinct);
        addKeyset(orderKeys, grouped ? having : parts);       // grouped rows are compared after grouping
        List<String> orders = orderTexts(orderKeys);
        addSelectFetchJoins(select.exprs(), cols);
        List<String> plainCols = List.copyOf(cols);
        if (!aliases.isEmpty()) {
            for (int i = 0; i < cols.size() && i < aliases.size(); i++) cols.set(i, cols.get(i) + " as " + aliases.get(i));
        }
        if (distinct) {
            for (String o : orders) {
                if (plainCols.stream().noneMatch(c -> o.startsWith(c + " "))) {
                    throw LqlMessage.DISTINCT_SORT_NOT_SELECTED.exception(o);
                }
            }
        }
        StringBuilder hql = new StringBuilder(160).append("select ").append(distinct ? "distinct " : "");
        appendJoined(hql, "", ", ", cols);
        fromClause(hql, root);
        appendJoined(hql, " where ", " and ", parts);
        appendJoined(hql, " group by ", ", ", keys);
        appendJoined(hql, " having ", " and ", having);
        appendJoined(hql, " order by ", ", ", orders);
        return finish(hql);
    }

    // ------------------------------------------------------------------ subqueries (ROADMAP M8)

    /** The alias of a query root: {@code e0} for the main entity, {@code s1} for a subquery root. */
    private String aliasOf(int root) {
        if (root == ownRoot || ownJoined.containsKey(root)) return alias("s", root);
        if (parent != null) return parent.aliasOf(root);
        return alias(rootPrefix, root);
    }

    /** The aliases {@code e0..e15} and {@code s0..s15}, made once: aliases are written many times per query. */
    private static final String[] E_ALIASES = aliases("e"), S_ALIASES = aliases("s");

    private static String[] aliases(String prefix) {
        String[] out = new String[16];
        for (int i = 0; i < out.length; i++) out[i] = prefix + i;
        return out;
    }

    private static String alias(String prefix, int root) {
        if (root >= 0 && root < 16) {
            if (prefix.equals("e")) return E_ALIASES[root];
            if (prefix.equals("s")) return S_ALIASES[root];
        }
        return prefix + root;
    }

    private int mainRoot() {
        return ownRoot >= 0 ? ownRoot : 0;
    }

    /**
     * Appends {@code head} and the parts joined by {@code sep}, or nothing when there is no part. Same text as
     * {@code String.join}, without the extra string.
     */
    private static void appendJoined(StringBuilder out, String head, String sep, List<String> parts) {
        if (parts.isEmpty()) return;
        out.append(head);
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) out.append(sep);
            out.append(parts.get(i));
        }
    }

    /**
     * Renders a subquery in brackets. Its own paths get their own joins; the outer roots are referenced by alias
     * (correlation). The order is kept only with a limit (S14); a subquery with a limit inside {@code in} is wrapped in
     * a derived table, because MariaDB cannot use {@code limit} directly there (error 1235).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SubqueryTest.java">SubqueryTest</a>):
     * {@snippet class="org.lambdaql.query.SubqueryTest" region="exists"}
     *
     * @param q          the subquery
     * @param notInValue for {@code !values.contains(x)}: the rendered outer value {@code x}; the subquery then gets
     *                   {@code and <value> = x} for NOT EXISTS (Q2). Otherwise null
     * @return the HQL in brackets
     */
    private String subquery(Expr.Subquery q, String notInValue) {
        noteRead(q.entity());
        q.joins().forEach(j -> noteRead(j.entity()));
        HqlRenderer inner = new HqlRenderer(model, evaluator, params, "s", "s" + q.root() + "j", evaluated, trace);
        inner.quiet = quiet;
        inner.readFailed = readFailed;
        inner.parent = this;
        inner.ownRoot = q.root();
        inner.ownRootClass = q.entity();
        Map<Integer, Class<?>> joined = q.joins().isEmpty() ? Map.of() : new LinkedHashMap<>();
        q.joins().forEach(j -> joined.put(j.root(), j.entity()));
        inner.ownJoined = joined;
        inner.ownLeftJoined = q.joins().isEmpty() ? java.util.Set.of()
                : q.joins().stream().filter(Expr.Subquery.Join::left).map(Expr.Subquery.Join::root)
                .collect(java.util.stream.Collectors.toSet());
        inner.captured = captured;
        Object[] cap = captured;
        // the entity joins inside the subquery (D51): join Entity sN on ...
        List<String> joinTexts = q.joins().isEmpty() ? List.of() : new ArrayList<>();
        for (Expr.Subquery.Join j : q.joins()) {
            inner.leftJoins = true;          // a path in an ON condition must not drop rows (as in fromClause)
            inner.onRoot = j.root();
            List<String> on = inner.whereParts(List.of(new Bound(j.on(), cap)));
            inner.leftJoins = false;
            inner.onRoot = -1;
            joinTexts.add((j.left() ? " left join " : " join ") + model.entityName(j.entity()) + " s" + j.root()
                    + " on " + (on.isEmpty() ? "1=1" : String.join(" and ", on)));
        }
        List<Bound> subWheres = new ArrayList<>(q.wheres().size());
        for (Pred p : q.wheres()) subWheres.add(new Bound(p, cap));
        List<String> parts = inner.whereParts(subWheres);
        String alias = "s" + q.root();
        // a selected value of one row (first(), or the rows of a limit) keeps the rows without the association, like the
        // outer select (J1): the first row is chosen first, then its value is read, which can be NULL
        inner.leftJoins = q.kind() == Expr.Subquery.Kind.SCALAR ? q.agg() == Expr.Subquery.Agg.NONE : q.limit() != null;
        String select = notInValue != null ? "1" : switch (q.kind()) {
            case EXISTS -> "1";
            case VALUES -> inner.value(q.select(), null);
            case SCALAR -> switch (q.agg()) {
                case NONE -> inner.value(q.select(), null);
                case COUNT -> "count(" + alias + ")";
                default -> q.agg().name().toLowerCase(java.util.Locale.ROOT) + "(" + inner.value(q.select(), null) + ")";
            };
        };
        inner.leftJoins = false;
        if (notInValue != null) parts.add(inner.value(q.select(), null) + " = " + notInValue);
        List<String> orders = q.limit() == null ? List.of()
                : inner.orderBy(q.entity(), q.sorts().isEmpty() ? List.of() : List.of(new SortBound(q.sorts(), cap)), true);
        // U22: in an UPDATE, a subquery that reads the target table and does not use the outer row is read through a
        // derived table, (select tN.v from (select ... as v ...) tN). MySQL rejects reading the target table of an
        // UPDATE in a subquery (error 1093); Hibernate 7 adds such a derived table on MySQL itself, Hibernate 6.6 does
        // not (measured on MySQL 8.4). The rows are the same on every database.
        boolean selfUpdate = notInValue == null && !inner.correlated && readsUpdateTarget(q);
        boolean wrap = (q.kind() == Expr.Subquery.Kind.VALUES && q.limit() != null && notInValue == null) || selfUpdate;
        StringBuilder hql = new StringBuilder(128).append("select ").append(select).append(wrap ? " as v" : "")
                .append(" from ").append(model.entityName(q.entity())).append(' ').append(alias);
        // path joins right after the root they start from, so an ON condition can use them (D51)
        java.util.function.IntConsumer pathsOf = r -> inner.joins.forEach((path, j) -> {
            if (j.root() == r) hql.append(j.left() ? " left join " : " join ").append(path).append(' ').append(j.alias());
        });
        pathsOf.accept(q.root());
        for (int k = 0; k < q.joins().size(); k++) {
            hql.append(joinTexts.get(k));
            pathsOf.accept(q.joins().get(k).root());
        }
        inner.joins.forEach((path, j) -> {
            if (j.root() != q.root() && !joined.containsKey(j.root()))
                hql.append(j.left() ? " left join " : " join ").append(path).append(' ').append(j.alias());
        });
        appendJoined(hql, " where ", " and ", parts);
        appendJoined(hql, " order by ", ", ", orders);
        if (q.limit() != null) hql.append(" limit ").append(q.limit());
        captured = cap;
        if (wrap) return "(select t" + q.root() + ".v from (" + hql + ") t" + q.root() + ")";
        return "(" + hql + ")";
    }

    // ------------------------------------------------------------------ order by

    private List<String> orderBy(Class<?> root, List<SortBound> sorts, boolean paged) {
        return orderTexts(orderKeys(root, sorts, paged));
    }

    /**
     * One key of the order by.
     *
     * @param text    the key as written in the HQL, for example {@code e0.price}
     * @param key     the key value ({@link Expr.Column} for a path and for an id tie-breaker)
     * @param dir     the direction with the NULL position, run-time directions already read
     * @param nonNull {@code true} if the key is never NULL (no {@code nulls} clause)
     * @param type    the Java type of the key for binding a keyset value, or {@code null} if not known
     */
    private record OrderKey(String text, Expr key, Direction dir, boolean nonNull, Class<?> type) {
    }

    /**
     * Reads the order by keys: the sort keys, then the id tie-breakers for paging (S9; a join adds the id of each joined
     * root, D44 and D45).
     *
     * @param root  the main entity class
     * @param sorts the sort keys, one entry per sort lambda
     * @param paged {@code true} to add the id tie-breakers
     * @return the keys in order; empty without a sort (D73)
     */
    private List<OrderKey> orderKeys(Class<?> root, List<SortBound> sorts, boolean paged) {
        List<OrderKey> out = new ArrayList<>();
        // no orderBy: no order by at all; the order of the rows is the developer's choice (ROADMAP D73)
        boolean sorted = sorts.stream().anyMatch(sort -> !sort.items().isEmpty());
        String id = paged && sorted ? model.idName(root).orElse(null) : null;
        boolean hasId = false;
        for (SortBound sort : sorts) {
            captured = sort.captured();
            leftJoins = true;
            for (SortItem item : sort.items()) {
                Direction d = sort.reversed() ? direction(item).reversed() : direction(item);
                out.add(new OrderKey(value(item.key(), null), item.key(), d, sortNonNull(item.key()), peerType(item.key())));
                // the key already gives every row its own place (S9, A5); keyset paging adds the id unless it is a key,
                // so the values to give are always "the sort keys, then the id" (D83)
                if (id != null && item.key() instanceof Expr.Column c && c.root() == mainRoot()
                        && (c.path().equals(List.of(id)) || (keyset == null && uniqueKey(root, c)))) {
                    hasId = true;
                }
            }
            leftJoins = false;
        }
        if (id != null && !hasId) out.add(idKey(mainRoot(), root, id, true));
        if (id != null && !distinctRows) {
            // a join can repeat the main row, so every joined root adds its id too (D44, D45);
            // distinct rows do not repeat, and a distinct select can only sort by its own columns
            for (int k = 0; k < entityJoins.size(); k++) {
                String jid = model.idName(entityJoins.get(k).entity()).orElse(null);
                if (jid == null) continue;
                // the id of a left-joined root is NULL without a match; keyset paging needs its NULL place fixed (D83)
                boolean nonNull = !(entityJoins.get(k).left() && keyset != null);
                OrderKey key = idKey(k + 1, entityJoins.get(k).entity(), jid, nonNull);
                if (out.stream().noneMatch(o -> o.text().equals(key.text()))) out.add(key);
            }
        }
        return out;
    }

    /**
     * The id of a root as an order key: {@code e0.id asc}.
     *
     * @param nonNull {@code false} for the id of a left-joined root in keyset paging: it gets {@code nulls first}
     */
    private OrderKey idKey(int root, Class<?> entity, String id, boolean nonNull) {
        Class<?> type = model.property(entity, id).map(EntityModel.Property::javaType).orElse(null);
        Expr.Column c = new Expr.Column(root, List.of(id), List.of(false), type, nonNull, false, null);
        return new OrderKey(aliasOf(root) + "." + id, c, Direction.ASC, nonNull, type);
    }

    /**
     * Writes the order by keys. For keyset paging with {@code before}, every key is reversed (D83).
     *
     * @param keys the keys
     * @return the texts, for example {@code e0.price asc nulls first}
     */
    private List<String> orderTexts(List<OrderKey> keys) {
        boolean flip = keyset != null && keyset.before() && !keyset.keepOrder();
        List<String> out = new ArrayList<>();
        for (OrderKey k : keys) {
            out.add(orderText(k, flip ? k.dir().reversed() : k.dir()));
        }
        return out;
    }

    /** One order by key with its direction and NULL position: {@code e0.price asc nulls first}. */
    private static String orderText(OrderKey k, Direction d) {
        return k.text() + (d.ascending() ? " asc" : " desc") + (k.nonNull() ? "" : d.nullsFirst() ? " nulls first" : " nulls last");
    }

    // ------------------------------------------------------------------ keyset paging (ROADMAP D83)

    /**
     * Adds the keyset condition (D83): the rows after the place in the order, or before it.
     * Each key has a condition "after this value" ({@code k > :v}, with {@code or k is null} when NULLs come last) and
     * "the same value" ({@code k = :v}); the keys are chained: {@code after1 or (same1 and (after2 or ...))}.
     * When the first key cannot be NULL (or NULLs come first), the chain starts with {@code k1 >= :v1 and (...)}, so the
     * database can read an index on the first key as a range.
     *
     * <p>Example: {@code orderBy(o -> asc(o.getPrice()))} after (150.0, 42) gives
     * {@code e0.price >= :p1 and (e0.price > :p1 or e0.id > :p2)}.
     *
     * @param keys  the order by keys (with the id tie-breakers)
     * @param parts the where or having parts; the condition is added here
     * @throws IllegalStateException    if the query has no sort
     * @throws IllegalArgumentException if the number of values is not the number of keys, or a key cannot be read
     *                                  from the row
     */
    private void addKeyset(List<OrderKey> keys, List<String> parts) {
        if (keyset == null) return;
        poison();           // the place (values, their null-ness, before/after) is not a captured value: not replayed
        if (keys.isEmpty()) throw new IllegalStateException(LqlMessage.KEYSET_NO_ORDER.format());
        Object[] values = keyset.row() != null ? rowKeys(keys, keyset.row()) : keyset.keys();
        if (values.length != keys.size()) {
            String names = String.join(", ", keys.stream().map(OrderKey::text).toList());
            throw new IllegalArgumentException(LqlMessage.KEYSET_KEY_COUNT.format(keys.size(), names, values.length));
        }
        List<String> params = new ArrayList<>();
        List<Direction> dirs = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) {
            params.add(values[i] == null ? null : bindUntraced(values[i], keys.get(i).type()));
            dirs.add(keyset.before() ? keys.get(i).dir().reversed() : keys.get(i).dir());
        }
        String c = keysetFirst(keys, dirs, params);
        if (c == null) {
            parts.add("1=0");                   // nothing comes after the place
            return;
        }
        if (parts.isEmpty()) {
            parts.add(c);
            return;
        }
        // joined with "and": a part with a top-level "or" needs brackets now
        parts.replaceAll(HqlRenderer::bracketOr);
        parts.add(bracketOr(c));
    }

    /** Puts brackets around a condition that has an {@code or} outside any brackets. */
    private static String bracketOr(String c) {
        int depth = 0;
        boolean quoted = false;
        for (int i = 0; i < c.length(); i++) {
            char ch = c.charAt(i);
            if (ch == '\'') quoted = !quoted;
            else if (!quoted && ch == '(') depth++;
            else if (!quoted && ch == ')') depth--;
            else if (!quoted && depth == 0 && c.startsWith(" or ", i)) return "(" + c + ")";
        }
        return c;
    }

    /** The chain from the first key, with the range form {@code k1 >= :v1 and (...)} when it gives the same rows. */
    private String keysetFirst(List<OrderKey> keys, List<Direction> dirs, List<String> params) {
        OrderKey k = keys.get(0);
        String p = params.get(0);
        // k1 >= v1 keeps the NULL rows out, so it is used only when no NULL row comes after v1
        if (keys.size() > 1 && p != null && (k.nonNull() || dirs.get(0).nullsFirst())) {
            String rest = keysetChain(keys, dirs, params, 1);
            String op = dirs.get(0).ascending() ? " > " : " < ";
            String gt = k.text() + op + p;
            if (rest == null) return gt;
            String wide = k.text() + (dirs.get(0).ascending() ? " >= " : " <= ") + p;
            return wide + " and (" + gt + " or " + (rest.contains(" and ") || rest.contains(" or ") ? "(" + rest + ")" : rest) + ")";
        }
        return keysetChain(keys, dirs, params, 0);
    }

    /**
     * The chain from key {@code i}: {@code after_i or (same_i and chain(i + 1))}.
     *
     * @return the condition, or {@code null} if no row comes after the place (FALSE)
     */
    private String keysetChain(List<OrderKey> keys, List<Direction> dirs, List<String> params, int i) {
        OrderKey k = keys.get(i);
        String p = params.get(i);
        String after = keyAfter(k, dirs.get(i), p);
        if (i == keys.size() - 1) return after;
        String rest = keysetChain(keys, dirs, params, i + 1);
        String same = p == null ? k.text() + " is null" : k.text() + " = " + p;
        String both = rest == null ? null : same + " and " + (rest.contains(" or ") ? "(" + rest + ")" : rest);
        if (after == null) return both;
        if (both == null) return after;
        return after + " or (" + both + ")";
    }

    /**
     * The rows after one value of one key, in the direction with its NULL position.
     * NULL is a place too: with {@code nulls first} every value comes after NULL, with {@code nulls last} nothing does.
     *
     * @param k   the key
     * @param d   the direction
     * @param p   the parameter of the value, or {@code null} for a NULL value
     * @return the condition, or {@code null} if no row comes after the value (FALSE)
     */
    private static String keyAfter(OrderKey k, Direction d, String p) {
        if (p == null) return !k.nonNull() && d.nullsFirst() ? k.text() + " is not null" : null;
        String cmp = k.text() + (d.ascending() ? " > " : " < ") + p;
        return k.nonNull() || d.nullsFirst() ? cmp : cmp + " or " + k.text() + " is null";
    }

    /**
     * Reads the sort key values of a row for {@code after(row)} and {@code before(row)}. Only a path of the main entity
     * can be read; a missing association gives NULL.
     *
     * @param keys the order by keys
     * @param row  the row
     * @return the values in key order
     * @throws IllegalArgumentException if a key is not a path of the main entity (a function, a value of a joined root)
     */
    private Object[] rowKeys(List<OrderKey> keys, Object row) {
        Object[] out = new Object[keys.size()];
        for (int i = 0; i < keys.size(); i++) {
            if (!(keys.get(i).key() instanceof Expr.Column c) || c.root() != mainRoot()) {
                throw new IllegalArgumentException(LqlMessage.KEYSET_KEY_NOT_READABLE.format(keys.get(i).text()));
            }
            Object v = row;
            for (String name : c.path()) {
                if (v == null) break;
                v = readProperty(v, name, keys.get(i).text());
            }
            out[i] = v;
        }
        return out;
    }

    /** Reads one property of a row for a keyset key; see {@link #readProperty(Object, String, java.util.function.Function)}. */
    private static Object readProperty(Object obj, String name, String key) {
        return readProperty(obj, name, cause -> new IllegalArgumentException(LqlMessage.KEYSET_KEY_NOT_READABLE.format(key), cause));
    }

    /**
     * Reads one property of an object: with its public getter ({@code getName}, {@code isActive}, {@code name}), else
     * with the field (ROADMAP D83). The keyset values of a row and the owners of a fetched collection (D87) are read
     * this way. A getter comes first, so an entity proxy gives the value of the entity, not of the proxy's own field.
     *
     * <p>Example: {@code readProperty(order, "customer", cause -> new IllegalStateException(cause))} calls
     * {@code order.getCustomer()}.
     *
     * @param obj         the object, not null
     * @param name        the property name, for example {@code customer}
     * @param notReadable makes the exception to throw when the value cannot be read; it gets the exception of the
     *                    getter, or null when there is no getter and no field
     * @return the value, may be null
     * @throws RuntimeException the exception from {@code notReadable} if neither a getter nor a field can be read, or if
     *                          the getter throws (for example a lazy association of a closed persistence context)
     */
    public static Object readProperty(Object obj, String name, java.util.function.Function<Throwable, RuntimeException> notReadable) {
        Class<?> type = obj.getClass();
        java.util.concurrent.ConcurrentHashMap<String, Object> readers = PROPERTY_READERS.get(type);
        Object reader = readers.get(name);
        if (reader == null) {
            reader = findReader(obj, name);
            readers.putIfAbsent(name, reader);
        }
        try {
            if (reader instanceof java.lang.reflect.Method m) return m.invoke(obj);
            if (reader instanceof java.lang.reflect.Field f) return f.get(obj);
        } catch (java.lang.reflect.InvocationTargetException e) {
            // for example a lazy association of a row read in a closed persistence context
            throw notReadable.apply(e.getCause());
        } catch (IllegalAccessException e) {
            throw notReadable.apply(e);
        }
        throw notReadable.apply(null);
    }

    /** Stands for a property that {@link #readProperty} cannot read: no usable getter and no field. */
    private static final Object NO_READER = new Object();

    /**
     * The reader of each property for {@link #readProperty}, by class and property name: a public getter
     * ({@link java.lang.reflect.Method}), a field made accessible ({@link java.lang.reflect.Field}), or
     * {@link #NO_READER}. Found once per class and name, so the lookup makes no exception on later calls (a record key,
     * {@code isActive}, a field). A {@code ClassValue}, so the entries go away with the class (also a proxy class).
     */
    private static final ClassValue<java.util.concurrent.ConcurrentHashMap<String, Object>> PROPERTY_READERS = new ClassValue<>() {
        @Override
        protected java.util.concurrent.ConcurrentHashMap<String, Object> computeValue(Class<?> type) {
            return new java.util.concurrent.ConcurrentHashMap<>();
        }
    };

    /**
     * Finds how {@link #readProperty} reads a property of the class of {@code obj}: the first public getter of
     * {@code getX}, {@code isX} and {@code x} that can be called from here; if the first one found cannot be called, or
     * there is none, a field {@code x} of the class or a super class.
     *
     * @param obj  an object of the class
     * @param name the property name
     * @return the getter, the field (accessible), or {@link #NO_READER}
     */
    private static Object findReader(Object obj, String name) {
        String cap = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        for (String m : List.of("get" + cap, "is" + cap, name)) {
            java.lang.reflect.Method method;
            try {
                method = obj.getClass().getMethod(m);
            } catch (NoSuchMethodException e) {
                continue;                                   // try the next name
            }
            boolean callable = method.canAccess(java.lang.reflect.Modifier.isStatic(method.getModifiers()) ? null : obj);
            if (callable) return method;
            break;                                          // as Method.invoke would fail: read the field instead
        }
        for (Class<?> c = obj.getClass(); c != null; c = c.getSuperclass()) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
                // look in the super class
            } catch (RuntimeException e) {
                break;                                      // the module does not open the field
            }
        }
        return NO_READER;
    }

    /**
     * Finds the direction of one key. Run-time values are read now (S10).
     *
     * @param item the key
     * @return the direction with the NULL position
     */
    private Direction direction(SortItem item) {
        if (item.kind() == SortItem.Kind.SORT || item.arg() != null) return (Direction) decide(in -> direction(item, in[0]), item.arg());
        return item.kind() == SortItem.Kind.ASC ? Direction.ASC : Direction.DESC;
    }

    /**
     * Finds the direction of a key from its run-time value (S10): the direction itself for {@code sort(x, dir)}, or
     * the NULL position for {@code asc(x, nullsFirst)} and {@code desc(x, nullsFirst)}.
     *
     * <p>Example: {@code desc(o.getPrice(), first)} with {@code first = true} gives {@link Direction#DESC_NULLS_FIRST}.
     *
     * @param item the key, with a run-time argument
     * @param v    the value of the argument
     * @return the direction with the NULL position
     * @throws LambdaAnalysisException if the value is null
     */
    private static Direction direction(SortItem item, Object v) {
        if (item.kind() == SortItem.Kind.SORT) {
            if (v instanceof Direction d) return d;
            throw LqlMessage.SORT_DIRECTION_NULL.exception(item);
        }
        boolean asc = item.kind() == SortItem.Kind.ASC;
        boolean first = switch (v) {
            case org.lambdaql.query.Nulls n -> n == org.lambdaql.query.Nulls.FIRST;
            case Boolean b -> b;
            case Number n -> n.intValue() != 0;
            case null, default -> throw LqlMessage.NULLS_FIRST_NULL.exception(item);
        };
        if (asc) return first ? Direction.ASC_NULLS_FIRST : Direction.ASC_NULLS_LAST;
        return first ? Direction.DESC_NULLS_FIRST : Direction.DESC_NULLS_LAST;
    }

    /**
     * Checks if a sort key can never be NULL, so it needs no {@code nulls} clause.
     * A column reached through an association can be NULL (left join), even if the column itself is not.
     *
     * @param e the key
     * @return {@code true} if the key is never NULL
     */
    private boolean sortNonNull(Expr e) {
        return switch (e) {
            // a non-null value is still NULL behind a missing association, unless every association step is required (A4)
            case Expr.Column c -> c.nonNull() && !nullableRoot(c.root()) && allStepsRequired(c);
            case Expr.Const c -> !c.isNull();
            case Expr.Case c -> c.values().stream().allMatch(this::sortNonNull) && sortNonNull(c.otherwise());
            case Expr.Arith a -> sortNonNull(a.left()) && sortNonNull(a.right()) && a.op() != ArithOp.DIV && a.op() != ArithOp.REM;
            case Expr.Neg n -> sortNonNull(n.operand());
            default -> false;
        };
    }

    // ------------------------------------------------------------------ folding

    /**
     * Decides the parts that use only captured values and constants, the way Java does: left to right,
     * and an {@code &&} / {@code ||} stops at the first part that decides it.
     * So {@code min == null || o.getPrice() > min} with {@code min == null} gives TRUE, and the compare
     * with the null value is never rendered (Java never runs it either).
     * The parts before the deciding part are still checked, because Java runs them first
     * (for example {@code o.getPrice() > min || min == null} throws, like Java).
     *
     * @param p a normalized condition
     * @return the condition without captured-only parts, or a {@link Pred.Bool}
     */
    private Pred fold(Pred p) {
        return switch (p) {
            case Pred.Cmp c when isHostLike(c.left()) && isHostLike(c.right()) ->
                    bool((Boolean) decide(in -> javaCompare(c.op(), in[0], in[1], c.nullSafe()), c.left(), c.right()));
            case Pred.IsNull n when isHostLike(n.operand()) -> bool((Boolean) decide(IS_NULL, n.operand()));
            // a column that is never NULL (id, primitive, nullable = false), unless its root is left-joined
            case Pred.IsNull n when n.operand() instanceof Expr.Column c && c.nonNull() && !c.association().contains(true)
                    && !nullableRoot(c.root()) -> Pred.Bool.FALSE;
            case Pred.Truth t when isHostLike(t.operand()) -> bool((Boolean) decide(in -> truthValue(in[0], t), t.operand()));
            case Pred.Not n -> {
                Pred x = fold(n.operand());
                yield x instanceof Pred.Bool b ? bool(!b.value()) : x == n.operand() ? n : new Pred.Not(x);
            }
            case Pred.And a -> junction(a.items(), true);
            case Pred.Or o -> junction(o.items(), false);
            default -> p;
        };
    }

    private Pred junction(List<Pred> items, boolean and) {
        List<Pred> kept = new ArrayList<>();
        for (Pred item : items) {
            Pred f = fold(item);
            if (f instanceof Pred.Bool b) {
                if (b.value() == and) continue;         // TRUE in AND, FALSE in OR: no effect
                checkRunnable(kept);                    // Java ran the parts before this one
                return b;                               // FALSE in AND, TRUE in OR: decides
            }
            kept.add(f);
        }
        if (kept.isEmpty()) return bool(and);
        if (kept.size() == 1) return kept.get(0);
        return and ? new Pred.And(kept) : new Pred.Or(kept);
    }

    /**
     * Renders parts only to find errors (for example a null value in {@code >}), then removes
     * the parameters and joins that this made.
     *
     * @param parts the parts Java runs before a deciding part
     */
    private void checkRunnable(List<Pred> parts) {
        if (parts.isEmpty()) return;
        int paramCount = params.size();
        java.util.Set<String> joinKeys = new java.util.HashSet<>(joins.keySet());
        for (Pred part : parts) pred(part);
        new ArrayList<>(params.keySet()).subList(paramCount, params.size()).forEach(params::remove);
        joins.keySet().retainAll(joinKeys);
    }

    private static Pred bool(boolean v) {
        return v ? Pred.Bool.TRUE : Pred.Bool.FALSE;
    }

    private static boolean truthValue(Object v, Pred where) {
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.intValue() != 0;
        throw LqlMessage.NULL_BOOLEAN_CONDITION.exception(where);
    }

    // ------------------------------------------------------------------ conditions

    private String pred(Pred p) {
        return switch (p) {
            case Pred.Bool b -> b.value() ? "1=1" : "1=0";
            case Pred.And a -> join(a.items(), " and ");
            case Pred.Or o -> join(o.items(), " or ");
            case Pred.Cmp c -> cmp(c.op(), c.left(), c.right(), c.nullSafe());
            case Pred.IsNull n -> isNull(n.operand(), true);
            case Pred.Truth t -> truth(t.operand(), true);
            case Pred.In in -> in(in.value(), in.values(), true);
            case Pred.Like l -> like(l);
            case Pred.Not n -> switch (n.operand()) {
                case Pred.IsNull x -> isNull(x.operand(), false);
                case Pred.Truth t -> truth(t.operand(), false);
                case Pred.In in -> in(in.value(), in.values(), false);
                case Pred.Cmp c -> cmp(c.op().negate(), c.left(), c.right(), c.nullSafe());
                case Pred.Like l -> like((Pred.Like) Pred.not(l));
                default -> "not (" + pred(n.operand()) + ")";
            };
        };
    }

    /**
     * Renders a value chosen by conditions (ROADMAP D62): {@code case when c1 then v1 ... else v end}.
     *
     * <p>Example: {@code o.isActive() ? 1 : 2} renders {@code case when e0.active = true then 1 else 2 end}.
     *
     * @param c    the case
     * @param peer the type of the other side of a comparison, for literals (may be null)
     * @return the HQL
     */
    private String caseWhen(Expr.Case c, Class<?> peer) {
        StringBuilder sb = new StringBuilder("case");
        for (int i = 0; i < c.conds().size(); i++) {
            sb.append(" when ").append(pred(c.conds().get(i))).append(" then ").append(value(c.values().get(i), peer));
        }
        return sb.append(" else ").append(value(c.otherwise(), peer)).append(" end").toString();
    }

    /**
     * Renders a text match as {@code like} with the escape character {@code !}: {@code %}, {@code _} and {@code !}
     * in the text are escaped, so {@code startsWith("50%")} finds only texts that start with "50%".
     * A constant becomes a literal; a captured value is bound. A captured {@code null} is an error (Java would throw).
     *
     * <p>Example: {@code o.getName().startsWith(p)} with {@code p = "Ki"} renders {@code e0.name like :p1 escape '!'}
     * with the value {@code Ki%}; with Kotlin {@code ignoreCase = true}: {@code lower(e0.name) like :p1 escape '!'}.
     *
     * @param l the match
     * @return the HQL
     */
    private String like(Pred.Like l) {
        String x = value(l.value(), null);
        if (l.ignoreCase()) x = "lower(" + x + ")";
        String rhs = l.text() instanceof Expr.Const c
                ? literal(new Expr.Const(likePattern(l, c.value()), org.objectweb.asm.Type.getType(String.class)), String.class)
                : bindHost(in -> likePattern(l, in[0]), l.text());
        return x + (l.negated() ? " not like " : " like ") + rhs + " escape '!'";
    }

    /**
     * Makes the pattern of a text match: {@code %}, {@code _} and {@code !} in the text are escaped with {@code !},
     * the text is made lower case for {@code ignoreCase}, and {@code %} is added on the open sides.
     *
     * <p>Example: {@code startsWith(p)} with {@code p = "50%"} gives {@code 50!%%}.
     *
     * @param l the match
     * @param t the text, from the lambda code or captured
     * @return the pattern
     * @throws LambdaAnalysisException if the text is null (Java would throw)
     */
    private static String likePattern(Pred.Like l, Object t) {
        if (t == null) throw LqlMessage.LIKE_TEXT_NULL.exception(l.toString());
        String text = t.toString();
        if (l.ignoreCase()) text = text.toLowerCase(java.util.Locale.ROOT);
        String esc = text.replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return switch (l.kind()) {
            case PREFIX -> esc + "%";
            case SUFFIX -> "%" + esc;
            case ANY -> "%" + esc + "%";
        };
    }

    private String join(List<Pred> items, String sep) {
        List<String> out = new ArrayList<>();
        for (Pred item : items) {
            String s = pred(item);
            out.add(isComposite(item) ? "(" + s + ")" : s);
        }
        return String.join(sep, out);
    }

    private static boolean isComposite(Pred p) {
        return p instanceof Pred.And || p instanceof Pred.Or;
    }

    private String cmp(CmpOp op, Expr a, Expr b, boolean nullSafe) {
        if (isHostLike(a) && isHostLike(b)) {
            return (Boolean) decide(in -> javaCompare(op, in[0], in[1], nullSafe), a, b) ? "1=1" : "1=0";
        }
        String whole = wholeNumberCompare(op, a, b);
        if (whole != null) return whole;
        a = wideFor(a, b);
        b = wideFor(b, a);
        if (nullSafe) {
            if (isHostLike(b)) return nullSafeWithValue(op, a, b);
            if (isHostLike(a)) return nullSafeWithValue(op, b, a);
            // two entity values: the SQL meaning (D48); a row with a NULL value does not match
            String text = value(a, null) + " " + op.symbol() + " " + value(b, null);
            if (!nonNull(a) || !nonNull(b)) sqlMeaning(text);
            return text;
        }
        // at most one side is a value here: two values were decided above
        Expr host = isHostLike(a) ? a : isHostLike(b) ? b : null;
        if ((op == CmpOp.EQ || op == CmpOp.NE) && host != null && (Boolean) decide(IS_NULL, host)) {
            String nulled = value(a, peerType(b)) + " " + op.symbol() + " " + value(b, peerType(a));
            nullCaptured(nulled, autoUnboxed(host));
            return nulled;
        }
        String text = value(a, peerType(b)) + " " + op.symbol() + " " + value(b, peerType(a));
        if ((op == CmpOp.EQ || op == CmpOp.NE) && !isHostLike(a) && !isHostLike(b) && (!nonNull(a) || !nonNull(b))) sqlMeaning(text);
        return text;
    }

    /**
     * An integer column compared with a captured value that is not a whole number of the column type (2.5, 1e20):
     * the value is rounded in the direction that keeps the result of the comparison, and bound as a parameter of the
     * column type (ROADMAP D80). The rows are the same as the database gives for the value itself, and the HQL is the
     * same for every value, so the query plan caches are reused.
     * <ul>
     *   <li>{@code col > 2.5} and {@code col <= 2.5}: rounded down ({@code col > :p1} with 2)</li>
     *   <li>{@code col >= 2.5} and {@code col < 2.5}: rounded up ({@code col >= :p1} with 3)</li>
     *   <li>{@code col = 2.5}: no row ({@code 1=0}); {@code col <> 2.5}: every row with a value ({@code col is not null})</li>
     *   <li>a rounded value out of the column range: the comparison is already decided ({@code 1=0} or {@code is not null})</li>
     * </ul>
     * A constant written in the lambda is not handled here: it never changes, so it stays a literal ({@code col >= 2.5}).
     *
     * <p>Example: {@code o.getCnt() >= half} with {@code half = 2.5} gives {@code e0.cnt >= :p1} and {@code p1 = 3}.
     *
     * @param op the operator, for {@code a op b}
     * @param a  one side
     * @param b  the other side
     * @return the condition, or {@code null} if this is not such a comparison
     */
    private String wholeNumberCompare(CmpOp op, Expr a, Expr b) {
        Expr.Column col;
        Expr host;
        if (a instanceof Expr.Column c && b instanceof Expr.Host) {
            col = c;
            host = b;
        } else if (b instanceof Expr.Column c && a instanceof Expr.Host) {
            col = c;
            host = a;
            op = op.flip();                                   // written as "col op value" from here
        } else {
            return null;
        }
        Class<?> type = col.javaType();
        if (!HostEvaluator.integral(type)) return null;
        CmpOp colOp = op;
        Whole whole = (Whole) decide(in -> whole(colOp, type, in[0]), host);
        if (whole == Whole.NOT_APPLICABLE) return null;
        String x = value(col, null);
        if (whole == Whole.NEVER) return "1=0";
        if (whole == Whole.ALWAYS) return x + " is not null";
        return x + " " + op.symbol() + " " + bindHost(in -> rounded(colOp, type, in[0]), host);
    }

    /** What {@link #wholeNumberCompare} does with a captured value. */
    private enum Whole {
        /** Not a number that is not a whole number of the column type: the usual comparison. */
        NOT_APPLICABLE,
        /** No row matches: {@code 1=0}. */
        NEVER,
        /** Every row with a value matches: {@code col is not null}. */
        ALWAYS,
        /** The rounded value is bound: {@code col op :pN}. */
        ROUNDED
    }

    /**
     * Decides how an integer column is compared with a captured value (ROADMAP D80), as described at
     * {@link #wholeNumberCompare}.
     *
     * <p>Example: {@code col = 2.5} gives {@link Whole#NEVER}; {@code col >= 2.5} gives {@link Whole#ROUNDED}; {@code
     * col >= 2} gives {@link Whole#NOT_APPLICABLE}.
     *
     * @param op   the operator, written as {@code col op value}
     * @param type the Java type of the column, a whole-number type
     * @param v    the captured value
     * @return the case
     */
    private static Whole whole(CmpOp op, Class<?> type, Object v) {
        if (!(v instanceof Number n) || HostEvaluator.exactWhole(n, type) != null) return Whole.NOT_APPLICABLE;
        java.math.BigDecimal d = HostEvaluator.decimal(n);
        if (d == null) return Whole.NOT_APPLICABLE;          // NaN and the infinities are rejected by the bind path
        java.math.BigDecimal bound = roundedBound(op, d);
        // = never matches a whole number; <> matches every value (a NULL column still does not match: SQL meaning)
        if (bound == null) return op == CmpOp.EQ ? Whole.NEVER : Whole.ALWAYS;
        java.math.BigDecimal[] range = HostEvaluator.range(type);
        boolean below = range != null && bound.compareTo(range[0]) < 0, above = range != null && bound.compareTo(range[1]) > 0;
        boolean greater = op == CmpOp.GT || op == CmpOp.GE;
        boolean always = false, never = false;
        if (below) { if (greater) always = true; else never = true; }
        if (above) { if (greater) never = true; else always = true; }
        return never ? Whole.NEVER : always ? Whole.ALWAYS : Whole.ROUNDED;
    }

    /**
     * Rounds a value that is not a whole number in the direction that keeps the result of {@code col op value}:
     * down for {@code >} and {@code <=}, up for {@code >=} and {@code <}.
     *
     * <p>Example: 2.5 with {@code >=} gives 3.
     *
     * @param op the operator, written as {@code col op value}
     * @param d  the value
     * @return the rounded value, or {@code null} for {@code =} and {@code <>}
     */
    private static java.math.BigDecimal roundedBound(CmpOp op, java.math.BigDecimal d) {
        return switch (op) {
            case GT, LE -> d.setScale(0, java.math.RoundingMode.FLOOR);
            case GE, LT -> d.setScale(0, java.math.RoundingMode.CEILING);
            default -> null;
        };
    }

    /**
     * Makes the bound value of a comparison that {@link #whole} decided as {@link Whole#ROUNDED}: the rounded value as
     * the column type.
     *
     * <p>Example: 2.5 with {@code >=} and an {@code int} column gives the {@code Integer} 3.
     *
     * @param op   the operator, written as {@code col op value}
     * @param type the Java type of the column
     * @param v    the captured value, a number that is not a whole number of {@code type}
     * @return the value to bind ({@code BigInteger} for a {@code BigInteger} column)
     */
    private static Object rounded(CmpOp op, Class<?> type, Object v) {
        java.math.BigDecimal bound = roundedBound(op, HostEvaluator.decimal((Number) v));
        return type == java.math.BigInteger.class ? bound.toBigIntegerExact() : HostEvaluator.convert(bound, type);
    }

    /**
     * Writes a whole-number calculation or aggregate as {@code cast(... as Double)} when it is compared with a captured
     * {@code double} or {@code float}. Hibernate gives a parameter the type of the other side, so 2.5 would be refused as a
     * whole number. The type of the captured value decides, not the value, so the HQL is the same for every value. A plain
     * column is not changed ({@link #wholeNumberCompare} rounds the value, and an index still works).
     *
     * <p>Example: {@code o.getCnt() * 2 > half} gives {@code cast((e0.cnt * 2) as Double) > :p1}.
     *
     * @param e     one side
     * @param other the other side
     * @return the side to write
     */
    private static Expr wideFor(Expr e, Expr other) {
        if (e instanceof Expr.Column || isHostLike(e) || !(other instanceof Expr.Host h)) return e;
        Class<?> t = h.javaType();
        boolean fraction = t == double.class || t == Double.class || t == float.class || t == Float.class;
        return fraction && org.lambdaql.engine.sem.Normalizer.wholeInSql(e) ? Expr.Func.cast(e, org.objectweb.asm.Type.DOUBLE_TYPE) : e;
    }

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(HqlRenderer.class);

    /**
     * Logs a comparison with a null captured value (LQL-4045): at DEBUG when the null came through javac's automatic
     * unboxing (the author did not write a method call on it), else at WARN (D48). The trace records the message.
     *
     * <p>Example: {@code o.getName() == name} with {@code name = null} logs {@code e0.name = :p1} at WARN.
     *
     * @param text        the condition text
     * @param autoUnboxed {@code true} when the null came through automatic unboxing
     */
    private void nullCaptured(String text, boolean autoUnboxed) {
        if (trace != null) trace.log(RenderStep.LogKind.NULL_CAPTURED, text, autoUnboxed);
        if (!quiet) logNullCaptured(text, autoUnboxed);
    }

    /**
     * Writes the message of {@link #nullCaptured} without recording it; a replayed {@link RenderTemplate} writes it too.
     *
     * <p>Example: {@code logNullCaptured("e0.name = :p1", false)} logs {@code [LQL-4045] ...} at WARN.
     *
     * @param text        the condition text
     * @param autoUnboxed {@code true} to log at DEBUG instead of WARN
     */
    static void logNullCaptured(String text, boolean autoUnboxed) {
        if (autoUnboxed) {
            if (LOG.isDebugEnabled()) LOG.debug("{}", LqlMessage.NULL_CAPTURED_COMPARE.format(text));
        } else if (LOG.isWarnEnabled()) {
            LOG.warn("{}", LqlMessage.NULL_CAPTURED_COMPARE.format(text));
        }
    }

    private static boolean autoUnboxed(Expr e) {
        return e instanceof Expr.Host h && h.autoUnboxed();
    }
    private static final java.util.Set<String> MEANING_LOGGED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static final java.util.Set<String> MIXED_LOGGED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * D48: entity values are compared with the SQL meaning; tell (DEBUG, once per condition text) when NULL rows drop
     * out. The trace records the message.
     *
     * <p>Example: {@code o.getCustomer() != c} logs {@code e0.customer <> :p1}.
     *
     * @param condition the condition text
     */
    private void sqlMeaning(String condition) {
        if (trace != null) trace.log(RenderStep.LogKind.SQL_MEANING, condition, false);
        if (!quiet) logSqlMeaning(condition);
    }

    /**
     * Writes the message of {@link #sqlMeaning} without recording it (DEBUG, once per text); a replayed
     * {@link RenderTemplate} writes it too.
     *
     * <p>Example: {@code logSqlMeaning("e0.customer <> :p1")}.
     *
     * @param condition the condition text
     */
    static void logSqlMeaning(String condition) {
        if (LOG.isDebugEnabled() && MEANING_LOGGED.add(condition)) LOG.debug("{}", LqlMessage.SQL_NULL_MEANING.format(condition));
    }

    private String nullSafeWithValue(CmpOp op, Expr column, Expr host) {
        boolean isNull = (Boolean) decide(IS_NULL, host);
        String col = value(column, null);
        if (isNull) {
            // D48: the SQL meaning, = NULL / <> NULL match no row; the value is known only now, so warn when it runs
            String text = col + " " + op.symbol() + " " + bindHost(NULL_VALUE, host);
            nullCaptured(text, autoUnboxed(host));
            return text;
        }
        String param = host instanceof Expr.Const c ? literal(c, peerType(column)) : bindCaptured(host, peerType(column));
        if (op == CmpOp.EQ) return col + " = " + param;
        // an entity value compared with a non-null value: the SQL meaning (D48), a NULL column does not match
        if (!nonNull(column)) sqlMeaning(col + " <> " + param);
        return col + " <> " + param;
    }

    private String isNull(Expr e, boolean positive) {
        if (isHostLike(e)) return (Boolean) decide(IS_NULL, e) == positive ? "1=1" : "1=0";
        return value(e, null) + (positive ? " is null" : " is not null");
    }

    private String truth(Expr e, boolean positive) {
        if (e instanceof Expr.Subquery q && q.kind() == Expr.Subquery.Kind.EXISTS) {
            return (positive ? "exists " : "not exists ") + subquery(q, null);
        }
        if (isHostLike(e)) {
            return (Boolean) decide(in -> truthValue(in[0], new Pred.Truth(e)), e) == positive ? "1=1" : "1=0";
        }
        String x = value(e, null);
        if (positive) return x + " = true";
        // the SQL meaning (D48): a NULL Boolean is not false
        if (!nonNull(e)) sqlMeaning(x + " = false");
        return x + " = false";
    }

    /**
     * Reads the values of a captured IN operand: a collection, an array (also of primitives), or any other
     * {@code Iterable}, such as a Kotlin progression ({@code 5 downTo 1}, {@code 1..9 step 2}).
     *
     * <p>Example (Kotlin): {@code it.status in 5 downTo 1} reads as {@code e0.status in (5, 4, 3, 2, 1)}.
     *
     * @param v the captured value, not null
     * @return the values in order
     */
    private static Collection<?> inValues(Object v) {
        if (v instanceof Collection<?> col) return col;
        if (v instanceof Object[] array) return Arrays.asList(array);
        List<Object> list = new ArrayList<>();
        if (v.getClass().isArray()) {
            for (int i = 0; i < java.lang.reflect.Array.getLength(v); i++) list.add(java.lang.reflect.Array.get(v, i));
            return list;
        }
        if (v instanceof Iterable<?> it) {
            for (Object o : it) list.add(o);
            return list;
        }
        throw LqlMessage.INTERNAL_ERROR.exception("IN operand " + v.getClass().getName());
    }

    /** What {@link #in} does with a captured list. */
    private enum InCase {
        /** The list is empty. */
        EMPTY,
        /** An integer column and no element is a whole number of its type: no element can match. */
        ALL_DROPPED,
        /** An integer column and some elements are not whole numbers of its type: those are left out. */
        FILTERED,
        /** Not a column, of a whole-number type, and some elements are not whole numbers: written as literals. */
        LITERALS,
        /** The elements are converted and bound as one list. */
        PLAIN,
        /**
         * Neither a collection nor an array (any other {@code Iterable}, such as a Kotlin progression). It may be read
         * only once, so it is read one time into a list and the trace is poisoned.
         */
        ITERABLE
    }

    /**
     * Decides how a captured IN list is written. Checks the list first, as Java would fail. Any other
     * {@code Iterable} is not read here ({@link InCase#ITERABLE}), because it may be read only once.
     *
     * <p>Example: {@code List.of(1, 2.5)} for an {@code int} column gives {@link InCase#FILTERED}.
     *
     * @param v      the captured collection, array or {@code Iterable}
     * @param column {@code true} when the other side is a plain column
     * @param peer   the Java type of the other side, or {@code null}
     * @return the case
     * @throws LambdaAnalysisException if the list is null or has a null element
     */
    private static InCase inCase(Object v, boolean column, Class<?> peer) {
        if (v == null) throw LqlMessage.IN_COLLECTION_NULL.exception();
        if (!(v instanceof Collection<?>) && !v.getClass().isArray()) return InCase.ITERABLE;
        Collection<?> c = inValues(v);
        if (c.stream().anyMatch(Objects::isNull)) {
            throw LqlMessage.IN_COLLECTION_NULL_ELEMENT.exception();
        }
        if (c.isEmpty()) return InCase.EMPTY;
        boolean fraction = HostEvaluator.integral(peer)
                && c.stream().anyMatch(o -> o instanceof Number n && HostEvaluator.exactWhole(n, peer) == null);
        if (!fraction) return InCase.PLAIN;
        if (!column) return InCase.LITERALS;
        return inKept(c, peer).isEmpty() ? InCase.ALL_DROPPED : InCase.FILTERED;
    }

    /**
     * Makes the bound list of {@link InCase#FILTERED}: the elements that are whole numbers of the column type (or not
     * numbers), converted to that type.
     *
     * <p>Example: {@code List.of(1, 2.5, 3L)} for an {@code int} column gives {@code [1, 3]}.
     *
     * @param v    the captured collection or array, without null elements
     * @param peer the Java type of the column
     * @return the kept elements
     */
    private static List<Object> inKept(Object v, Class<?> peer) {
        List<Object> kept = new ArrayList<>();
        for (Object o : inValues(v)) if (!(o instanceof Number n) || HostEvaluator.exactWhole(n, peer) != null) kept.add(HostEvaluator.convert(o, peer));
        return kept;
    }

    /**
     * Makes the bound list of {@link InCase#PLAIN}: every element converted to the type of the other side.
     *
     * <p>Example: {@code new int[] {1, 2}} for a {@code Long} column gives {@code [1L, 2L]}.
     *
     * @param v    the captured collection or array, without null elements
     * @param peer the Java type of the other side, or {@code null}
     * @return the converted elements
     */
    private static List<Object> inList(Object v, Class<?> peer) {
        List<Object> list = new ArrayList<>();
        for (Object o : inValues(v)) list.add(HostEvaluator.convert(o, peer));
        return list;
    }

    private String in(Expr value, Expr values, boolean positive) {
        if (values instanceof Expr.Subquery q) {
            String x = value(value, null);
            // D48: the SQL meaning, NOT IN; it gives no rows when the subquery has a NULL
            if (!positive) sqlMeaning(x + " not in (subquery)");
            return x + (positive ? " in " : " not in ") + subquery(q, null);
        }
        Class<?> peer = peerType(value);
        boolean column = value instanceof Expr.Column;
        InCase k = (InCase) decide(in -> inCase(in[0], column, peer), values);
        Collection<?> once = null;          // an Iterable that is not a collection, read one time
        if (k == InCase.ITERABLE) {
            once = inValues(readPoisoned(values));        // read outside the traced steps
            k = inCase(once, column, peer);
        }
        if (k == InCase.EMPTY) {
            if (positive) return "1=0";
            // "not in" is meant only for rows that have the association, for an empty list too (the same rows as with a
            // list that matches nothing); a path with Kotlin ?. has no such check
            Expr.Column step = JoinPlanner.strictStep(value);
            return step == null ? "1=1" : value(step, null) + " is not null";
        }
        String x = value(value, null);
        // an integer column and elements that are not whole numbers of its type (2.5, 1e20): those can never match,
        // so they are left out and the rest is bound as one list (ROADMAP D80; the database gives the same rows)
        if (k == InCase.ALL_DROPPED) return positive ? "1=0" : x + " is not null";    // NOT IN: a NULL value still does not match
        if (k == InCase.FILTERED) {
            if (!positive && !nonNull(value)) sqlMeaning(x + " not in (...)");
            String param = once != null ? bindRaw(inKept(once, peer)) : bindHost(in -> inKept(in[0], peer), values);
            return x + (positive ? " in (" : " not in (") + param + ")";
        }
        if (k == InCase.LITERALS) {
            Collection<?> c = once != null ? once : inValues(readPoisoned(values));    // the values go into the text
            poison();                                     // also when they were read as an Iterable above
            List<String> literals = new ArrayList<>();
            for (Object o : c) literals.add(o instanceof Number n ? decimalLiteral(n) : bindUntraced(o, peer));
            String text = String.join(", ", literals);
            if (positive) return x + " in (" + text + ")";
            if (!nonNull(value)) sqlMeaning(x + " not in (...)");
            return x + " not in (" + text + ")";
        }
        String param = once != null ? bindRaw(inList(once, peer)) : bindHost(in -> inList(in[0], peer), values);
        if (positive) return x + " in (" + param + ")";
        // D48: the SQL meaning; a NULL value is not "not in" the list
        if (!nonNull(value)) sqlMeaning(x + " not in (...)");
        return x + " not in (" + param + ")";
    }

    // ------------------------------------------------------------------ values

    private String value(Expr e, Class<?> peer) {
        return switch (e) {
            case Expr.Column c -> path(c);
            case Expr.Root r -> aliasOf(r.root());                       // an entity in a select: select e1 (D70)
            case Expr.Host h -> {
                if ((Boolean) decide(IS_NULL, h)) {
                    // D48: a null captured value is bound as NULL (SQL meaning: no row matches); known only now
                    String p = bindHost(NULL_VALUE, h);
                    nullCaptured(h.expr() + " -> " + p, h.autoUnboxed());
                    yield p;
                }
                yield bindCaptured(h, peer);
            }
            case Expr.Const c -> literal(c, peer);
            // the parts of a calculation keep their own Java types: status / 2.0 compared with an int column stays / 2.0
            case Expr.Arith a -> a.op() == ArithOp.REM
                    ? "mod(" + value(a.left(), null) + ", " + value(a.right(), null) + ")"
                    : "(" + operand(a.left()) + " " + a.op().symbol() + " " + operand(a.right()) + ")";
            case Expr.Neg n -> "-(" + value(n.operand(), null) + ")";
            case Expr.Coalesce c -> "coalesce(" + value(c.first(), peer) + ", " + value(c.second(), peerType(c.first())) + ")";
            case Expr.Case c -> caseWhen(c, peer);
            case Expr.Subquery q -> subquery(q, null);
            case Expr.Aggregate a -> switch (a.fn()) {
                case COUNT_ALL -> "count(*)";
                case COUNT_DISTINCT -> "count(distinct " + value(a.arg(), null) + ")";
                default -> a.fn().name().toLowerCase(java.util.Locale.ROOT) + "(" + value(a.arg(), null) + ")";
            };
            case Expr.Window w -> window(w);
            // a database function: always function('<key>' as <type>, ...) (ROADMAP M11, D31)
            case Expr.Func f when f.isCast() -> "cast(" + value(f.args().get(0), null) + " as " + f.sql() + ")";
            // the unit is a keyword, not a value: timestampadd(day, 30, e0.updateAt) (ROADMAP D94)
            case Expr.Func f when f.builtin() && f.key().equals("timestampadd") ->
                    "timestampadd(" + f.sql() + ", " + value(f.args().get(0), null) + ", " + value(f.args().get(1), null) + ")";
            case Expr.Func f when f.builtin() && f.key().equals("trunc") -> "trunc(" + value(f.args().get(0), null) + ", " + f.sql() + ")";
            // a standard HQL function from a String method: lower(e0.name), substring(e0.name, 1, 3) (ROADMAP D74)
            case Expr.Func f when f.builtin() -> {
                StringBuilder out = new StringBuilder(f.key()).append('(');
                for (int k = 0; k < f.args().size(); k++) out.append(k == 0 ? "" : ", ").append(value(f.args().get(k), null));
                yield out.append(')').toString();
            }
            case Expr.Func f -> {
                StringBuilder out = new StringBuilder("function('").append(f.key().replace("'", "''")).append("' as ").append(f.asType());
                for (Expr arg : f.args()) out.append(", ").append(value(arg, null));
                yield out.append(')').toString();
            }
            default -> throw LqlMessage.VALUE_NOT_RENDERABLE.exception(e);
        };
    }

    /** Decimals of a {@code BigDecimal} parameter in a calculation; the other 28 of the 38 digits are before the point. */
    private static final int DECIMALS = 10;

    /**
     * Writes one side of a calculation. A captured {@code BigDecimal} gets its own type, {@code cast(:p1 as
     * BigDecimal(38,10))}: without it, Hibernate gives the parameter the type of the other side, so on some databases
     * 1.001 next to a {@code numeric(12,2)} column would become 1.00 (ROADMAP D93). The type is the same for every value,
     * so the query plan is reused. A value with more digits is written as a literal, so nothing is cut.
     *
     * <p>Example: {@code l.getAmount().multiply(rate)} gives {@code e0.amount * cast(:p1 as BigDecimal(38,10))}.
     *
     * @param e one side of a calculation
     * @return the HQL
     */
    private String operand(Expr e) {
        if (!(e instanceof Expr.Host h) || h.javaType() != java.math.BigDecimal.class) return value(e, null);
        if (!(Boolean) decide(FITS_DECIMAL, h)) {
            return decimalLiteral((java.math.BigDecimal) readPoisoned(h));     // the value goes into the text
        }
        return "cast(" + value(h, null) + " as BigDecimal(38," + DECIMALS + "))";
    }

    /**
     * Checks that a captured value of a calculation can be bound as {@code BigDecimal(38,10)} without cutting digits:
     * it is not a {@code BigDecimal} (null), or it has at most 10 decimals and 28 digits before the point.
     */
    private static final RenderStep.PureDecision FITS_DECIMAL = in -> {
        if (!(in[0] instanceof java.math.BigDecimal d)) return true;
        java.math.BigDecimal bare = d.stripTrailingZeros();
        return bare.scale() <= DECIMALS && bare.precision() - bare.scale() <= 38 - DECIMALS;
    };

    /**
     * Writes a constant from the lambda code as an HQL literal.
     * The value is converted to the type of the other side first (for example {@code 1} to a {@code Boolean} column
     * gives {@code true}, {@code 100} to a {@code Double} column gives {@code 100.0}).
     * Values that have no safe literal form (NaN, infinity) are bound instead.
     *
     * @param c    the constant
     * @param peer Java type of the other side, or {@code null}
     * @return the HQL literal
     */
    private String literal(Expr.Const c, Class<?> peer) {
        Object v = c.value();
        if (v == null) return "null";
        if (peer == Boolean.class && v instanceof Integer i) return i != 0 ? "true" : "false";
        if (peer == Character.class && v instanceof Integer i) return quote(String.valueOf((char) i.intValue()));
        Object x = HostEvaluator.convert(v, peer);
        return switch (x) {
            case String s -> quote(s);
            case Boolean b -> b ? "true" : "false";
            case Long l -> l + "L";
            case Integer i -> i.toString();
            case Short sh -> sh.toString();
            case Byte b -> b.toString();
            case Double d when Double.isFinite(d) -> java.math.BigDecimal.valueOf(d).toPlainString() + (d == Math.rint(d) && !java.math.BigDecimal.valueOf(d).toPlainString().contains(".") ? ".0" : "");
            case Float f when Float.isFinite(f) -> new java.math.BigDecimal(f.toString()).toPlainString() + "F";
            case java.math.BigDecimal bd -> bd.toPlainString() + "BD";
            case Character ch -> quote(String.valueOf(ch));
            case Enum<?> en -> en.getDeclaringClass().getName() + "." + en.name();
            default -> {
                // no literal form (NaN, a date): bound. The value comes from the lambda code, so it is the same on
                // every call; the check and the conversion run again when the trace is replayed
                Object y = bindable(model, x, peer);
                if (HostEvaluator.integral(peer) && y instanceof Number n && !peer.isInstance(y)) yield decimalLiteral(n);
                EntityModel m = model;
                yield bindHost(in -> bindable(m, x, peer));
            }
        };
    }

    private static String quote(String s) {
        return "'" + s.replace("'", "''") + "'";
    }

    private String path(Expr.Column c) {
        String expr = aliasOf(c.root());
        Class<?> owner0 = rootClass(c.root());
        if (owner0 != null && model.isRow(owner0)) {
            // a component of a derived row: its own column name
            return expr + "." + org.lambdaql.engine.sem.RowModel.columnName(c.path().get(0));
        }
        List<String> names = c.path();
        if (parent != null && c.root() != ownRoot && !ownJoined.containsKey(c.root())) {
            // a column of an outer root: this subquery and the ones between it and that root are correlated
            for (HqlRenderer r = this; r.parent != null && r.ownRoot != c.root() && !r.ownJoined.containsKey(c.root()); r = r.parent) {
                r.correlated = true;
            }
            for (int i = 0; i < names.size() - 1; i++) {
                boolean fkOnly = c.idPath() && i == names.size() - 2;
                if (c.association().get(i) && !fkOnly) {
                    throw LqlMessage.SUBQUERY_OUTER_PATH.exception(String.join(".", names));
                }
            }
            return expr + "." + String.join(".", names);
        }
        if (dmlRoot != null) {
            for (int i = 0; i < names.size() - 1; i++) {
                boolean fkOnly = c.idPath() && i == names.size() - 2;
                if (c.association().get(i) && !fkOnly) return subqueryPath(c, i);
            }
            return expr + "." + String.join(".", names);
        }
        boolean missing = nullableRoot(c.root());         // the step before can be missing: then this one can be too
        for (int i = 0; i < names.size(); i++) {
            boolean last = i == names.size() - 1;
            boolean fkOnly = c.idPath() && i == names.size() - 2;
            if (!last && c.association().get(i) && !fkOnly) {
                if (c.root() == onRoot) throw LqlMessage.JOIN_ON_OWN_PATH.exception(String.join(".", names));
                String key = expr + "." + names.get(i);
                boolean left = (leftJoins && (missing || !requiredStep(c, i))) || whereLeftJoins.contains(JoinPlanner.key(c.root(), names.subList(0, i + 1)));
                int owner = c.root();
                if (parent != null) noteRead(stepClass(rootClass(c.root()), names, i));
                Join join = joins.computeIfAbsent(key, k -> new Join(joinPrefix + (joins.size() + 1), left, owner, false));
                missing = join.left();
                expr = join.alias();
            } else {
                expr = expr + "." + names.get(i);
            }
        }
        return expr;
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Binds a captured value that is not null, converted to the type of the other side.
     * 2.5 or 1e20 for a whole-number type that is not a plain column comparison (a comparison with a column is
     * rounded and bound by wholeNumberCompare, D80) is written as a decimal literal, so the database compares the
     * value itself. Hibernate types the parameter as the column type and would refuse or cut it (D48 B8).
     * A literal puts the value into the text, so the trace is poisoned.
     *
     * <p>Example: {@code o.getId() == id} with {@code id = 7} and a {@code Long} id binds {@code 7L} as {@code :p1}.
     *
     * @param host the captured value
     * @param type the Java type of the other side, or {@code null}
     * @return {@code :pN}, or a decimal literal such as {@code 2.5BD}
     * @throws LambdaAnalysisException if the value is an entity that was never saved (D82)
     */
    private String bindCaptured(Expr host, Class<?> type) {
        EntityModel m = model;
        if (!HostEvaluator.integral(type)) return bindHost(in -> bindable(m, in[0], type), host);
        if ((Boolean) decide(in -> notOfType(m, in[0], type), host)) {
            return decimalLiteral((Number) bindable(m, readPoisoned(host), type));     // the value goes into the text
        }
        // the decision above already checked the same value (D82) and runs first in a replay too: only convert it
        return bindHost(in -> HostEvaluator.convert(in[0], type), host);
    }

    /**
     * Binds a value that is not read through {@link #decide} or {@link #bindHost} (keyset values, DML rows, the
     * elements of an IN list written as literals), like {@link #bindCaptured}. The trace cannot replay it, so it is
     * poisoned.
     *
     * <p>Example: the keyset value 150.0 for a {@code Double} key binds {@code :p1}.
     *
     * @param v    the value, not null
     * @param type the Java type of the other side, or {@code null}
     * @return {@code :pN}, or a decimal literal such as {@code 2.5BD}
     * @throws LambdaAnalysisException if the value is an entity that was never saved (D82)
     */
    private String bindUntraced(Object v, Class<?> type) {
        poison();
        Object x = bindable(model, v, type);
        if (HostEvaluator.integral(type) && x instanceof Number n && !type.isInstance(x)) return decimalLiteral(n);
        return bindRaw(x);
    }

    /**
     * Checks and converts a value to bind: an entity is compared by its id (D82), and Hibernate cannot bind one that
     * was never saved.
     *
     * <p>Example: {@code bindable(model, 7, Long.class)} gives {@code 7L}.
     *
     * @param model entity information
     * @param v     the value, not null
     * @param type  the Java type of the other side, or {@code null}
     * @return the converted value
     * @throws LambdaAnalysisException if the value is an entity that was never saved
     */
    private static Object bindable(EntityModel model, Object v, Class<?> type) {
        if (model.hasNoId(v)) throw LqlMessage.ENTITY_NOT_SAVED.exception(v.getClass().getSimpleName());
        return HostEvaluator.convert(v, type);
    }

    /**
     * Tells whether a value for a whole-number type is, after conversion, a number of another type (2.5, 1e20): then it
     * is written as a decimal literal instead of bound.
     *
     * <p>Example: 2.5 for {@code Integer} gives {@code true}; 2 gives {@code false}.
     *
     * @param model entity information
     * @param v     the value, not null
     * @param type  a whole-number Java type
     * @return {@code true} for a literal
     * @throws LambdaAnalysisException if the value is an entity that was never saved (D82)
     */
    private static boolean notOfType(EntityModel model, Object v, Class<?> type) {
        Object x = bindable(model, v, type);
        return x instanceof Number && !type.isInstance(x);
    }

    /** A number as an HQL decimal literal, for example {@code 2.5BD} (D48 B8). */
    private static String decimalLiteral(Number n) {
        return java.util.Objects.requireNonNull(HostEvaluator.decimal(n)).toPlainString() + "BD";
    }

    /**
     * Adds a bind parameter. It records nothing: a caller other than {@link #bindHost} must poison the trace first.
     *
     * <p>Example: the first call gives {@code :p1}.
     *
     * @param v the value, may be null
     * @return {@code :pN}
     */
    private String bindRaw(Object v) {
        String name = "p" + (params.size() + 1);
        params.put(name, v);
        return ":" + name;
    }

    /** A decision: the value is null. */
    private static final RenderStep.PureDecision IS_NULL = in -> in[0] == null;

    /** A conversion that binds NULL (for a null captured value, D48). */
    private static final RenderStep.Conversion NULL_VALUE = in -> null;

    /**
     * Reads captured values and makes a decision from them. This and {@link #bindHost} are the only places that read
     * captured values for a replayable rendering ({@link #readPoisoned} poisons the trace), so the trace sees every
     * value the text depends on. The caller must branch on the returned outcome, not on the values, so a replay that
     * calls the same {@code fn} gets the same answer.
     *
     * <p>Example: {@code (Boolean) decide(IS_NULL, host)} tells whether {@code host} is null.
     *
     * @param fn the decision; it must use only fixed information (operators, types, nodes, {@code model}), never
     *           captured values or parameter numbers of this call
     * @param in the places to read, in the order of {@code fn}'s input array
     * @return what {@code fn} returned
     * @throws LambdaAnalysisException if a value cannot be computed, or {@code fn} throws it
     */
    private Object decide(RenderStep.Decision fn, Expr... in) {
        int[] slots = trace == null ? null : new int[in.length];
        Object outcome = fn.decide(readAll(in, slots));
        if (slots != null) trace.decide(fn, slots, outcome);
        return outcome;
    }

    /**
     * Reads captured values, converts them to one value and binds it as a parameter. Only {@code :pN} goes into the
     * text, so the same text fits every value.
     *
     * <p>Example: {@code bindHost(in -> likePattern(l, in[0]), l.text())} binds {@code Ki%} for {@code startsWith(p)}.
     *
     * @param fn the conversion; it must use only fixed information (operators, types, nodes, {@code model}), never
     *           captured values or parameter numbers of this call
     * @param in the places to read, in the order of {@code fn}'s input array (none for a value from the lambda code)
     * @return {@code :pN}
     * @throws LambdaAnalysisException if a value cannot be computed, or {@code fn} throws it
     */
    private String bindHost(RenderStep.Conversion fn, Expr... in) {
        int[] slots = trace == null ? null : new int[in.length];
        String param = bindRaw(fn.convert(readAll(in, slots)));
        if (slots != null) trace.bind(param.substring(1), fn, slots);
        return param;
    }

    /**
     * Reads the values of {@link #decide} and {@link #bindHost}, and records a slot for each place when there is a trace.
     *
     * <p>Example: {@code readAll(new Expr[] {left, right}, new int[2])} gives both values and fills the two slots.
     *
     * @param in    the places to read
     * @param slots gets the slot of each place, or null without a trace
     * @return the values, in the order of {@code in}
     */
    private Object[] readAll(Expr[] in, int[] slots) {
        Object[] values = new Object[in.length];
        for (int i = 0; i < in.length; i++) {
            if (slots != null) slots[i] = trace.slot(captured, in[i]);
            values[i] = read(in[i]);
        }
        return values;
    }

    /**
     * Reads a captured value that goes into the text itself (a literal, an id, a value of a DML assignment). It poisons
     * the trace first and records nothing, because a poisoned trace is never kept.
     *
     * <p>Example: {@code decimalLiteral((BigDecimal) readPoisoned(h))} writes a {@code BigDecimal} with too many decimals
     * as a literal.
     *
     * @param e an expression without entity parts
     * @return the value, may be null
     * @throws LambdaAnalysisException if the value cannot be computed
     */
    private Object readPoisoned(Expr e) {
        poison();
        return read(e);
    }

    /**
     * Marks this rendering as not replayable, because a captured value goes into the text (a literal) or a value is
     * read or bound outside {@link #decide} and {@link #bindHost}. Does nothing without a trace.
     *
     * <p>Example: a {@code BigDecimal} with 12 decimals in a calculation is written as a literal and poisons the trace.
     */
    private void poison() {
        if (trace != null) trace.poison();
    }

    /**
     * Computes a captured value once per rendering, however often the renderer needs it: {@code n.incrementAndGet()} in a
     * condition runs one time, as in Java. The key is the place in the lambda (the node itself) and the captured values
     * of that lambda object, so each row of a batch insert has its own values. Only {@link #readAll} and
     * {@link #readPoisoned} call this.
     *
     * @param e an expression without entity parts
     * @return the value, may be null
     */
    private Object read(Expr e) {
        if (e instanceof Expr.Const) return evaluator.eval(e, captured);
        Object known = evaluated.get(captured, e);
        if (known != EvalMemo.NONE) return known;
        if (quiet && !readFailed) throw new AssertionError("HQL shape cache: the rendering reads a captured value that the template"
                + " did not read, so it would be computed again: " + e);
        Object v = evaluator.eval(e, captured);
        evaluated.put(captured, e, v);
        return v;
    }

    /**
     * Writes a window function (ROADMAP D96). The order keys are written like the keys of {@code orderBy}.
     *
     * @param w the window function
     * @return for example {@code sum(e0.price) over (partition by e0.status order by e0.id asc)}
     */
    private String window(Expr.Window w) {
        StringBuilder out = new StringBuilder(w.fn()).append('(')
                .append(w.arg() != null ? value(w.arg(), null) : w.fn().equals("count") ? "*" : "").append(") over (");
        if (!w.partition().isEmpty()) {
            out.append("partition by ").append(w.partition().stream().map(k -> value(k, null)).collect(java.util.stream.Collectors.joining(", ")));
        }
        if (!w.order().isEmpty()) {
            List<OrderKey> keys = new ArrayList<>();
            for (SortItem i : w.order()) keys.add(new OrderKey(value(i.key(), null), i.key(), direction(i), sortNonNull(i.key()), null));
            out.append(w.partition().isEmpty() ? "" : " ").append("order by ")
                    .append(keys.stream().map(k -> orderText(k, k.dir())).collect(java.util.stream.Collectors.joining(", ")));
        }
        return out.append(')').toString();
    }

    private static boolean isHostLike(Expr e) {
        return switch (e) {
            case Expr.Column c -> false;
            case Expr.Subquery q -> false;
            case Expr.Aggregate a -> false;
            case Expr.Window w -> false;
            case Expr.Func f -> false;
            case Expr.Arith a -> isHostLike(a.left()) && isHostLike(a.right());
            case Expr.Neg n -> isHostLike(n.operand());
            case Expr.Coalesce c -> isHostLike(c.first()) && isHostLike(c.second());
            case Expr.Case c -> false;
            case Expr.Root r -> false;
            default -> true;
        };
    }

    private static boolean nonNull(Expr e) {
        return switch (e) {
            case Expr.Column c -> c.nonNull();
            case Expr.Const c -> !c.isNull();
            default -> false;
        };
    }

    private static Class<?> peerType(Expr e) {
        return e instanceof Expr.Column c ? c.javaType() : e instanceof Expr.Host h ? h.javaType() : null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean javaCompare(CmpOp op, Object a, Object b, boolean nullSafe) {
        boolean numbers = a instanceof Number && b instanceof Number;
        if (op == CmpOp.EQ || op == CmpOp.NE) {
            boolean same = numbers && !(a instanceof java.math.BigDecimal && b instanceof java.math.BigDecimal)
                    ? compareNumbers((Number) a, (Number) b) == 0 : Objects.equals(a, b);
            return same == (op == CmpOp.EQ);
        }
        if (a == null || b == null) throw LqlMessage.NULL_ORDER_COMPARE.exception(op);
        int c = numbers ? compareNumbers((Number) a, (Number) b) : ((Comparable) a).compareTo(b);
        return switch (op) {
            case LT -> c < 0;
            case LE -> c <= 0;
            case GT -> c > 0;
            case GE -> c >= 0;
            default -> false;
        };
    }

    /**
     * Compares two numbers like Java: as {@code double} when one of them is a {@code double} or {@code float}, else by
     * their exact values, so two {@code long} ids above 2^53 stay different.
     *
     * <p>Example: 9007199254740993 and 9007199254740992 give 1; 5 and 5.0 give 0.
     *
     * @param x a number
     * @param y a number
     * @return negative, 0 or positive
     */
    private static int compareNumbers(Number x, Number y) {
        boolean floating = x instanceof Double || x instanceof Float || y instanceof Double || y instanceof Float;
        return floating ? Double.compare(x.doubleValue(), y.doubleValue())
                : HostEvaluator.decimal(x).compareTo(HostEvaluator.decimal(y));
    }
}
