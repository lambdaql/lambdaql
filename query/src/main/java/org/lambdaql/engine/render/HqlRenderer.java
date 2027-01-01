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
        HqlRenderer inner = new HqlRenderer(model, evaluator, params, "d", "dj", evaluated);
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
        this(model, new HostEvaluator(loader), new LinkedHashMap<>(), "e", "j", new EvalMemo());
    }

    /** A renderer for a nested select that shares the parameters of its parent statement. */
    private HqlRenderer(EntityModel model, HostEvaluator evaluator, Map<String, Object> params, String rootPrefix, String joinPrefix,
                        EvalMemo evaluated) {
        this.model = model;
        this.evaluator = evaluator;
        this.params = params;
        this.rootPrefix = rootPrefix;
        this.joinPrefix = joinPrefix;
        this.evaluated = evaluated;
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
     */
    public record Bound(Pred pred, Object[] captured) {
    }

    /**
     * The sort keys of one sort lambda, with the captured values of that lambda.
     * A {@code SortSpec} made of several lambdas gives one {@code SortBound} per lambda.
     *
     * @param items    the keys in order
     * @param captured the captured values of the sort lambda (used to read run-time directions)
     * @param reversed {@code true} to reverse every key (direction and NULL position), for {@code SortSpec.reversed()}
     */
    public record SortBound(List<SortItem> items, Object[] captured, boolean reversed) {
        /**
         * Makes sort keys that are not reversed.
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
            return new SortBound(items, captured, !reversed);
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
        return render(distinctRows ? "count(distinct e0)" : "count(e0)", root, wheres, List.of(), false, false);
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
        return render("count(*)", root, wheres, List.of(), false, false);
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
        return render("1", root, wheres, List.of(), false, false);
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
        return render((distinctRows ? "distinct " : "") + rootPrefix + "0", root, wheres, sorts, paged, true);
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
            HqlRenderer inner = new HqlRenderer(model, evaluator, params, "x", "k", evaluated);
            String id = idOf(root);
            String nested = inner.render("x0." + id + " as id", root, wheres, scope.sorts(), true, false).hql() + " limit " + scope.limit();
            return "e0." + id + " in (select t.id from (" + nested + ") t)";
        }
        String where = dmlWhere(wheres);
        if (scope.id() == null) return where;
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
        return now == null ? null : name + " = " + bindRaw(now);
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
            Object x = eval(v);
            if (x == null) {
                if (a.target().nonNull()) {
                    throw LqlMessage.ASSIGN_NULL_NOT_NULL.exception(String.join(".", a.target().path()));
                }
                return "null";
            }
            boolean association = a.target().association().get(a.target().association().size() - 1);
            return association ? bindRaw(x) : bind(x, a.target().javaType());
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
     */
    public record ValueBound(List<Expr> exprs, Object[] captured) {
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
        HqlRenderer inner = new HqlRenderer(model, evaluator, params, "s", "s" + q.root() + "j", evaluated);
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
        if (keys.isEmpty()) throw new IllegalStateException(LqlMessage.KEYSET_NO_ORDER.format());
        Object[] values = keyset.row() != null ? rowKeys(keys, keyset.row()) : keyset.keys();
        if (values.length != keys.size()) {
            String names = String.join(", ", keys.stream().map(OrderKey::text).toList());
            throw new IllegalArgumentException(LqlMessage.KEYSET_KEY_COUNT.format(keys.size(), names, values.length));
        }
        List<String> params = new ArrayList<>();
        List<Direction> dirs = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) {
            params.add(values[i] == null ? null : bind(values[i], keys.get(i).type()));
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
        String cap = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        for (String m : List.of("get" + cap, "is" + cap, name)) {
            try {
                java.lang.reflect.Method method = obj.getClass().getMethod(m);
                return method.invoke(obj);
            } catch (NoSuchMethodException e) {
                // try the next name
            } catch (java.lang.reflect.InvocationTargetException e) {
                // for example a lazy association of a row read in a closed persistence context
                throw notReadable.apply(e.getCause());
            } catch (IllegalAccessException e) {
                break;
            }
        }
        for (Class<?> c = obj.getClass(); c != null; c = c.getSuperclass()) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(obj);
            } catch (NoSuchFieldException e) {
                // look in the super class
            } catch (IllegalAccessException | RuntimeException e) {
                break;
            }
        }
        throw notReadable.apply(null);
    }

    /**
     * Finds the direction of one key. Run-time values are read now (S10).
     *
     * @param item the key
     * @return the direction with the NULL position
     */
    private Direction direction(SortItem item) {
        if (item.kind() == SortItem.Kind.SORT) {
            if (eval(item.arg()) instanceof Direction d) return d;
            throw LqlMessage.SORT_DIRECTION_NULL.exception(item);
        }
        boolean asc = item.kind() == SortItem.Kind.ASC;
        if (item.arg() == null) return asc ? Direction.ASC : Direction.DESC;
        Object v = eval(item.arg());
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
                    bool(javaCompare(c.op(), eval(c.left()), eval(c.right()), c.nullSafe()));
            case Pred.IsNull n when isHostLike(n.operand()) -> bool(eval(n.operand()) == null);
            // a column that is never NULL (id, primitive, nullable = false), unless its root is left-joined
            case Pred.IsNull n when n.operand() instanceof Expr.Column c && c.nonNull() && !c.association().contains(true)
                    && !nullableRoot(c.root()) -> Pred.Bool.FALSE;
            case Pred.Truth t when isHostLike(t.operand()) -> bool(truthValue(eval(t.operand()), t));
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
        Object t = l.text() instanceof Expr.Const c ? c.value() : eval(l.text());
        if (t == null) throw LqlMessage.LIKE_TEXT_NULL.exception(l.toString());
        String text = t.toString();
        if (l.ignoreCase()) {
            x = "lower(" + x + ")";
            text = text.toLowerCase(java.util.Locale.ROOT);
        }
        String esc = text.replace("!", "!!").replace("%", "!%").replace("_", "!_");
        String pattern = switch (l.kind()) {
            case PREFIX -> esc + "%";
            case SUFFIX -> "%" + esc;
            case ANY -> "%" + esc + "%";
        };
        String rhs = l.text() instanceof Expr.Const
                ? literal(new Expr.Const(pattern, org.objectweb.asm.Type.getType(String.class)), String.class)
                : bindRaw(pattern);
        return x + (l.negated() ? " not like " : " like ") + rhs + " escape '!'";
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
            return javaCompare(op, eval(a), eval(b), nullSafe) ? "1=1" : "1=0";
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
        if ((op == CmpOp.EQ || op == CmpOp.NE) && ((isHostLike(a) && eval(a) == null) || (isHostLike(b) && eval(b) == null))) {
            String nulled = value(a, peerType(b)) + " " + op.symbol() + " " + value(b, peerType(a));
            nullCaptured(nulled, (isHostLike(a) && autoUnboxed(a)) || (isHostLike(b) && autoUnboxed(b)));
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
        if (!HostEvaluator.integral(type) || !(eval(host) instanceof Number n) || HostEvaluator.exactWhole(n, type) != null) return null;
        java.math.BigDecimal d = HostEvaluator.decimal(n);
        if (d == null) return null;                           // NaN and the infinities are rejected by the bind path
        String x = value(col, null);
        java.math.BigDecimal bound = switch (op) {
            case GT, LE -> d.setScale(0, java.math.RoundingMode.FLOOR);
            case GE, LT -> d.setScale(0, java.math.RoundingMode.CEILING);
            default -> null;
        };
        boolean always = false, never = false;
        if (bound == null) {
            // = never matches a whole number; <> matches every value (a NULL column still does not match: SQL meaning)
            if (op == CmpOp.EQ) never = true; else always = true;
        } else {
            java.math.BigDecimal[] range = HostEvaluator.range(type);
            boolean below = range != null && bound.compareTo(range[0]) < 0, above = range != null && bound.compareTo(range[1]) > 0;
            boolean greater = op == CmpOp.GT || op == CmpOp.GE;
            if (below) { if (greater) always = true; else never = true; }
            if (above) { if (greater) never = true; else always = true; }
        }
        if (never) return "1=0";
        if (always) return x + " is not null";
        Object param = type == java.math.BigInteger.class ? bound.toBigIntegerExact() : HostEvaluator.convert(bound, type);
        return x + " " + op.symbol() + " " + bindRaw(param);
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
     * unboxing (the author did not write a method call on it), else at WARN (D48).
     */
    private static void nullCaptured(String text, boolean autoUnboxed) {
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

    /** D48: entity values are compared with the SQL meaning; tell (DEBUG, once per condition text) when NULL rows drop out. */
    private static void sqlMeaning(String condition) {
        if (LOG.isDebugEnabled() && MEANING_LOGGED.add(condition)) LOG.debug("{}", LqlMessage.SQL_NULL_MEANING.format(condition));
    }

    private String nullSafeWithValue(CmpOp op, Expr column, Expr host) {
        Object v = eval(host);
        String col = value(column, null);
        if (v == null) {
            // D48: the SQL meaning, = NULL / <> NULL match no row; the value is known only now, so warn when it runs
            String text = col + " " + op.symbol() + " " + bindRaw(null);
            nullCaptured(text, autoUnboxed(host));
            return text;
        }
        String param = host instanceof Expr.Const c ? literal(c, peerType(column)) : bind(v, peerType(column));
        if (op == CmpOp.EQ) return col + " = " + param;
        // an entity value compared with a non-null value: the SQL meaning (D48), a NULL column does not match
        if (!nonNull(column)) sqlMeaning(col + " <> " + param);
        return col + " <> " + param;
    }

    private String isNull(Expr e, boolean positive) {
        if (isHostLike(e)) return (eval(e) == null) == positive ? "1=1" : "1=0";
        return value(e, null) + (positive ? " is null" : " is not null");
    }

    private String truth(Expr e, boolean positive) {
        if (e instanceof Expr.Subquery q && q.kind() == Expr.Subquery.Kind.EXISTS) {
            return (positive ? "exists " : "not exists ") + subquery(q, null);
        }
        if (isHostLike(e)) {
            return truthValue(eval(e), new Pred.Truth(e)) == positive ? "1=1" : "1=0";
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

    private String in(Expr value, Expr values, boolean positive) {
        if (values instanceof Expr.Subquery q) {
            String x = value(value, null);
            // D48: the SQL meaning, NOT IN; it gives no rows when the subquery has a NULL
            if (!positive) sqlMeaning(x + " not in (subquery)");
            return x + (positive ? " in " : " not in ") + subquery(q, null);
        }
        Object v = eval(values);
        if (v == null) throw LqlMessage.IN_COLLECTION_NULL.exception();
        Collection<?> c = inValues(v);
        if (c.stream().anyMatch(Objects::isNull)) {
            throw LqlMessage.IN_COLLECTION_NULL_ELEMENT.exception();
        }
        if (c.isEmpty()) {
            if (positive) return "1=0";
            // "not in" is meant only for rows that have the association, for an empty list too (the same rows as with a
            // list that matches nothing); a path with Kotlin ?. has no such check
            Expr.Column step = JoinPlanner.strictStep(value);
            return step == null ? "1=1" : value(step, null) + " is not null";
        }
        String x = value(value, null);
        List<Object> list = new ArrayList<>();
        Class<?> peer = peerType(value);
        // an integer column and elements that are not whole numbers of its type (2.5, 1e20): those can never match,
        // so they are left out and the rest is bound as one list (ROADMAP D80; the database gives the same rows)
        if (value instanceof Expr.Column && HostEvaluator.integral(peer)
                && c.stream().anyMatch(o -> o instanceof Number n && HostEvaluator.exactWhole(n, peer) == null)) {
            List<Object> kept = new ArrayList<>();
            for (Object o : c) if (!(o instanceof Number n) || HostEvaluator.exactWhole(n, peer) != null) kept.add(HostEvaluator.convert(o, peer));
            if (kept.isEmpty()) return positive ? "1=0" : x + " is not null";    // NOT IN: a NULL value still does not match
            if (!positive && !nonNull(value)) sqlMeaning(x + " not in (...)");
            return x + (positive ? " in (" : " not in (") + bindRaw(kept) + ")";
        }
        boolean exact = HostEvaluator.integral(peer)
                && c.stream().anyMatch(o -> o instanceof Number n && HostEvaluator.exactWhole(n, peer) == null);
        if (exact) {
            List<String> literals = new ArrayList<>();
            for (Object o : c) literals.add(o instanceof Number n ? decimalLiteral(n) : bind(o, peer));
            String text = String.join(", ", literals);
            if (positive) return x + " in (" + text + ")";
            if (!nonNull(value)) sqlMeaning(x + " not in (...)");
            return x + " not in (" + text + ")";
        }
        for (Object o : c) list.add(HostEvaluator.convert(o, peer));
        String param = bindRaw(list);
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
                Object v = eval(h);
                if (v == null) {
                    // D48: a null captured value is bound as NULL (SQL meaning: no row matches); known only now
                    String p = bindRaw(null);
                    nullCaptured(h.expr() + " -> " + p, h.autoUnboxed());
                    yield p;
                }
                yield bind(v, peer);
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
        if (eval(h) instanceof java.math.BigDecimal d) {
            java.math.BigDecimal bare = d.stripTrailingZeros();
            if (bare.scale() > DECIMALS || bare.precision() - bare.scale() > 38 - DECIMALS) return decimalLiteral(d);
        }
        return "cast(" + value(h, null) + " as BigDecimal(38," + DECIMALS + "))";
    }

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
            default -> bind(x, peer);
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

    private String bind(Object v, Class<?> type) {
        // an entity is compared by its id (D82); Hibernate cannot bind one that was never saved
        if (model.hasNoId(v)) throw LqlMessage.ENTITY_NOT_SAVED.exception(v.getClass().getSimpleName());
        Object x = HostEvaluator.convert(v, type);
        // 2.5 or 1e20 for a whole-number type that is not a plain column comparison (a comparison with a column is
        // rounded and bound by wholeNumberCompare, D80): written as a decimal literal, so the database compares the
        // value itself. Hibernate types the parameter as the column type and would refuse or cut it (D48 B8).
        if (HostEvaluator.integral(type) && x instanceof Number n && !type.isInstance(x)) return decimalLiteral(n);
        return bindRaw(x);
    }

    /** A number as an HQL decimal literal, for example {@code 2.5BD} (D48 B8). */
    private static String decimalLiteral(Number n) {
        return java.util.Objects.requireNonNull(HostEvaluator.decimal(n)).toPlainString() + "BD";
    }

    private String bindRaw(Object v) {
        String name = "p" + (params.size() + 1);
        params.put(name, v);
        return ":" + name;
    }

    /**
     * Computes a captured value once per rendering, however often the renderer needs it: {@code n.incrementAndGet()} in a
     * condition runs one time, as in Java. The key is the place in the lambda (the node itself) and the captured values
     * of that lambda object, so each row of a batch insert has its own values.
     *
     * @param e an expression without entity parts
     * @return the value, may be null
     */
    private Object eval(Expr e) {
        if (e instanceof Expr.Const) return evaluator.eval(e, captured);
        Object known = evaluated.get(captured, e);
        if (known != EvalMemo.NONE) return known;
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
