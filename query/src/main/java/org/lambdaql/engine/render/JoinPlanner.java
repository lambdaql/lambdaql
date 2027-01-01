package org.lambdaql.engine.render;

import org.lambdaql.engine.ir.Expr;
import org.lambdaql.engine.ir.Pred;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Chooses {@code join} or {@code left join} for the association paths of a condition (ROADMAP D36).
 * <p>
 * The default is {@code join} (inner): {@code o.getCustomer().getName().equals(x)} cannot be true for an order
 * without a customer (Java would even throw {@code NullPointerException}), so dropping those rows is right.
 * <p>
 * But a null guard can keep those rows: {@code o.getCustomer() == null || o.getCustomer().getName().equals(x)}
 * is {@code true} in Java for an order without a customer. An inner join would lose that order.
 * So a path becomes {@code left join} when the condition can be true for a row where that association is missing.
 * <p>
 * How it is checked: for a missing association, the null check of the association ({@code o.customer is null})
 * is true, and conditions on columns behind it ({@code j1.name = :p1}) are "unknown", because Java never reads them
 * on that row without an exception. All other conditions can be true or false. If some choice of them makes the
 * whole condition true (three-valued logic), the row must stay, so the join must be a left join.
 * When a missing parent association can keep rows, its child joins are left joins too.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java">SelectQueryTest</a>):
 * {@snippet class="org.lambdaql.query.SelectQueryTest" region="null-guard"}
 */
final class JoinPlanner {

    private JoinPlanner() {
    }

    /**
     * Makes the key of a join path.
     *
     * @param root  the root entity index
     * @param names the property names up to and including the association
     * @return for example {@code 0:customer.address}
     */
    static String key(int root, List<String> names) {
        return root + ":" + String.join(".", names);
    }

    // ------------------------------------------------------------------ where paths (D54, revised 2026-11-23)

    /**
     * The joins of a where condition and the steps that need a "the association exists" check.
     *
     * @param lefts  keys of the association steps that are left joins; the others are inner joins
     * @param guards for each left step, the column of that association (for {@code e0.customer is not null})
     */
    record WherePlan(Set<String> lefts, Map<String, Expr.Column> guards) {
    }

    /**
     * Chooses the join of every association step of a where condition (ROADMAP D54, revised 2026-11-23).
     * <p>
     * One rule for Java and Kotlin: a step is an inner join unless a row without that association can make the whole
     * condition true; then it is a left join. On such a row:
     * <ul>
     *   <li>a check of the association itself ({@code it.customer == null}) is true;</li>
     *   <li>a comparison through the step written with Kotlin {@code ?.} reads NULL columns (SQL meaning:
     *       {@code j1.name = 'Kim'} is unknown, {@code j1.name is null} is true);</li>
     *   <li>a comparison through the step written with {@code !!}, without a mark, or in Java is false: it is meant
     *       only for rows that have the association. When it could be true on NULL columns ({@code is null},
     *       {@code coalesce}), the renderer adds {@code e0.customer is not null} to it (see {@link #guard}).</li>
     * </ul>
     * Example: {@code it.customer!!.name == "Kim"} is an inner join; {@code it.status == 1 || it.customer!!.name == "Kim"}
     * is a left join (the order without a customer stays when its status is 1); {@code it.customer?.name == "Kim"
     * || it.customer!!.grade > 3} is an inner join (neither side can be true without a customer).
     *
     * @param condition all conditions of the query, joined with AND
     * @param required  tells whether step {@code i} of a column is an {@code optional = false} association (always inner)
     * @return the joins
     */
    static WherePlan plan(Pred condition, java.util.function.BiPredicate<Expr.Column, Integer> required) {
        if (!joinsAny(condition)) return NO_JOINS;
        Pred nnf = nnf(condition, false);
        Map<String, Expr.Column> stepColumns = new java.util.LinkedHashMap<>();
        Set<String> requiredSteps = new LinkedHashSet<>();
        for (Expr.Column c : columns(nnf)) {
            List<String> path = c.path();
            for (int i = 0; i < path.size() - 1; i++) {
                boolean fkOnly = c.idPath() && i == path.size() - 2;
                if (!c.association().get(i) || fkOnly) continue;
                String key = key(c.root(), path.subList(0, i + 1));
                stepColumns.putIfAbsent(key, prefixColumn(c, i + 1));
                if (required.test(c, i)) requiredSteps.add(key);
            }
        }
        List<String> keys = new ArrayList<>(stepColumns.keySet());
        keys.sort(java.util.Comparator.comparingInt(String::length));
        Set<String> lefts = new LinkedHashSet<>();
        for (String key : keys) {
            Expr.Column step = stepColumns.get(key);
            boolean parentLeft = false;
            for (int len = 1; len < step.path().size(); len++) parentLeft |= lefts.contains(key(step.root(), step.path().subList(0, len)));
            if (requiredSteps.contains(key) && !parentLeft) continue;        // behind a left join it can be missing too
            if (parentLeft || canKeepWithout(nnf, step.root(), step.path())) lefts.add(key);
        }
        Map<String, Expr.Column> guards = new java.util.LinkedHashMap<>();
        for (String key : lefts) guards.put(key, stepColumns.get(key));
        return new WherePlan(lefts, guards);
    }

    /** The plan of a condition without association steps: no left joins, no checks. */
    private static final WherePlan NO_JOINS = new WherePlan(Set.of(), Map.of());

    /**
     * Tells whether a condition goes through an association step that {@link #plan} would join. Most conditions
     * ({@code o.getId() == id}, no condition at all) have none, and planning them anyway made several maps and sets,
     * 1.3 to 2.7% of a query's time (profile, 2027-01-01). {@link #nnf} only moves negations, so the columns are the
     * same before and after it.
     */
    private static boolean joinsAny(Pred condition) {
        if (condition instanceof Pred.Bool) return false;
        for (Expr.Column c : columns(condition)) {
            List<String> path = c.path();
            for (int i = 0; i < path.size() - 1; i++) {
                boolean fkOnly = c.idPath() && i == path.size() - 2;
                if (c.association().get(i) && !fkOnly) return true;
            }
        }
        return false;
    }

    /**
     * Adds "the association exists" to the comparisons that need it (see {@link #plan}): a comparison through a
     * left-joined step written without {@code ?.} that could be true on the NULL columns of a missing association.
     * Other parts of the condition are not changed.
     *
     * <p>Example: with a left join of {@code customer}, {@code it.customer!!.name == null} becomes
     * {@code e0.customer is not null and j1.name is null}; {@code it.customer!!.name == "Kim"} stays as it is.
     *
     * @param part one where condition
     * @param plan the joins of the whole condition
     * @return the condition with the checks
     */
    static Pred guard(Pred part, WherePlan plan) {
        if (plan.guards().isEmpty()) return part;
        Pred nnf = nnf(part, false);
        Pred out = addGuards(nnf, plan);
        return out.equals(nnf) ? part : out;
    }

    private static Pred addGuards(Pred p, WherePlan plan) {
        return switch (p) {
            case Pred.And a -> a.items().stream().map(i -> addGuards(i, plan)).reduce(Pred.Bool.TRUE, Pred::and);
            case Pred.Or o -> o.items().stream().map(i -> addGuards(i, plan)).reduce(Pred.Bool.FALSE, Pred::or);
            case Pred.Bool b -> b;
            default -> {
                // the deepest step that needs the check is enough: its column is NULL when a parent is missing too
                Expr.Column need = null;
                for (Map.Entry<String, Expr.Column> g : plan.guards().entrySet()) {
                    Expr.Column step = g.getValue();
                    if (!strict(p, step.root(), step.path())) continue;
                    Value v = sqlValue(p, step.root(), step.path());
                    if ((v == null || v == Value.TRUE) && (need == null || step.path().size() > need.path().size())) need = step;
                }
                yield need == null ? p : Pred.and(Pred.not(new Pred.IsNull(need)), p);
            }
        };
    }

    /**
     * Tells whether a row without the association {@code missing} can make the condition (in NNF) true.
     * <p>
     * A literal that does not depend on the association can be true or false, and every literal is chosen on its own.
     * In NNF only AND and OR are above the literals, and making a literal true never makes an AND or OR less true.
     * So one look with all of these literals true is enough: if that is not TRUE, no other choice is.
     */
    private static boolean canKeepWithout(Pred nnf, int root, List<String> missing) {
        return evalNnf(nnf, root, missing) == Value.TRUE;
    }

    /** The highest value of the condition (FALSE, UNKNOWN, TRUE) on a row without the association. */
    private static Value evalNnf(Pred p, int root, List<String> missing) {
        return switch (p) {
            case Pred.Bool b -> b.value() ? Value.TRUE : Value.FALSE;
            case Pred.And a -> {
                Value out = Value.TRUE;
                for (Pred item : a.items()) {
                    Value v = evalNnf(item, root, missing);
                    if (v == Value.FALSE) yield Value.FALSE;
                    if (v == Value.UNKNOWN) out = Value.UNKNOWN;
                }
                yield out;
            }
            case Pred.Or o -> {
                Value out = Value.FALSE;
                for (Pred item : o.items()) {
                    Value v = evalNnf(item, root, missing);
                    if (v == Value.TRUE) yield Value.TRUE;
                    if (v == Value.UNKNOWN) out = Value.UNKNOWN;
                }
                yield out;
            }
            default -> {
                Value v = literalValue(p, root, missing);
                yield v != null ? v : Value.TRUE;
            }
        };
    }

    /**
     * The value of a literal (a single condition, or NOT of one) on a row without the association {@code missing}.
     * A comparison through a step written without {@code ?.} is FALSE when it could be true there: the renderer adds
     * the existence check to it.
     *
     * @return TRUE / FALSE / UNKNOWN, or {@code null} if it does not depend on the association or can be anything
     */
    private static Value literalValue(Pred lit, int root, List<String> missing) {
        Value v = sqlValue(lit, root, missing);
        if (strict(lit, root, missing) && (v == null || v == Value.TRUE)) return Value.FALSE;
        return v;
    }

    /** The SQL value of a literal on a row where the association is missing (its columns are NULL). */
    private static Value sqlValue(Pred lit, int root, List<String> missing) {
        if (lit instanceof Pred.Not n) {
            Value v = fixed(n.operand(), root, missing);
            if (v == null) return null;
            return switch (v) {
                case TRUE -> Value.FALSE;
                case FALSE -> Value.TRUE;
                case UNKNOWN -> Value.UNKNOWN;
            };
        }
        return fixed(lit, root, missing);
    }

    /**
     * Tells whether the literal reads a column behind {@code missing} through a step written without {@code ?.}
     * ({@code !!}, no mark, or Java) at {@code missing} or after it. Only the columns that Java reads on every row count:
     * {@code o.getStatus() == 1 ? "none" : o.getCustomer().getName()} does not read the customer when the status is 1, so
     * an order without a customer can match it.
     */
    private static boolean strict(Pred lit, int root, List<String> missing) {
        List<Expr.Column> read = new ArrayList<>();
        alwaysRead(lit, read);
        for (Expr.Column c : read) {
            if (c.root() != root || c.path().size() <= missing.size() || !startsWith(c.path(), missing)) continue;
            for (int i = missing.size() - 1; i < c.path().size() - 1; i++) {
                boolean fkOnly = c.idPath() && i == c.path().size() - 2;
                if (c.association().get(i) && !fkOnly && !c.safeStep(i)) return true;
            }
        }
        return false;
    }

    /**
     * Finds the deepest association step of a value that is written without {@code ?.}: the value is meant only for rows
     * that have this association. A path that reads only the foreign key ({@code o.getCustomer().getId()}) counts too.
     *
     * <p>Example: {@code o.getCustomer().getName()} gives the column {@code e0.customer}; {@code o.getName()} gives null.
     *
     * @param value a normalized value
     * @return the column of the association, or {@code null} if there is none
     */
    static Expr.Column strictStep(Expr value) {
        List<Expr.Column> read = new ArrayList<>();
        collect(value, read, true);
        Expr.Column out = null;
        for (Expr.Column c : read) {
            for (int i = 0; i < c.path().size() - 1; i++) {
                if (c.association().get(i) && !c.safeStep(i) && (out == null || i + 1 > out.path().size())) {
                    out = prefixColumn(c, i + 1);
                }
            }
        }
        return out;
    }

    /** The association column of the first {@code len} steps of a path ({@code e0.customer}). */
    private static Expr.Column prefixColumn(Expr.Column c, int len) {
        return new Expr.Column(c.root(), c.path().subList(0, len), c.association().subList(0, len), Object.class,
                false, false, c.safeCall().subList(0, len));
    }

    /** Negation normal form: NOT only directly on a single condition. */
    private static Pred nnf(Pred p, boolean neg) {
        return switch (p) {
            case Pred.Not n -> nnf(n.operand(), !neg);
            case Pred.And a -> a.items().stream().map(i -> nnf(i, neg)).reduce(neg ? Pred.Bool.FALSE : Pred.Bool.TRUE, neg ? Pred::or : Pred::and);
            case Pred.Or o -> o.items().stream().map(i -> nnf(i, neg)).reduce(neg ? Pred.Bool.TRUE : Pred.Bool.FALSE, neg ? Pred::and : Pred::or);
            case Pred.Bool b -> neg ? Pred.not(b) : b;
            default -> neg ? Pred.not(p) : p;
        };
    }

    private enum Value { TRUE, FALSE, UNKNOWN }

    /**
     * Gives the value of a single condition on a row where the association {@code missing} is NULL
     * (and its parent exists).
     *
     * @return TRUE / FALSE / UNKNOWN, or {@code null} if the condition does not depend on the association or can be
     *         anything: a condition that can be true on NULL ({@code coalesce}, a database function, a ternary)
     */
    private static Value fixed(Pred atom, int root, List<String> missing) {
        if (atom instanceof Pred.IsNull n && n.operand() instanceof Expr.Column c && c.root() == root
                && c.association().get(c.path().size() - 1)) {
            if (c.path().equals(missing)) return Value.TRUE;               // o.customer is null
            if (startsWith(missing, c.path())) return Value.FALSE;        // the parent exists
        }
        boolean behind = false;
        for (Expr.Column c : columns(atom)) {
            if (c.root() == root && c.path().size() > missing.size() && startsWith(c.path(), missing)) behind = true;
        }
        if (!behind) return null;
        if (nullTolerant(atom)) return null;                              // coalesce(j1.name, 'x') = 'x' can be true
        if (atom instanceof Pred.IsNull) return Value.TRUE;               // j1.name is null: the left join gives NULL
        return Value.UNKNOWN;                                             // j1.name = 'Kim' on NULL
    }

    /**
     * A condition that can be true when a column in it is NULL: coalesce, a database function, or a null-safe compare
     * of two entity values ({@code is not distinct from}). A null-safe compare with a captured value or a constant is
     * written as {@code =} or {@code <>} (D48), which is never true on NULL.
     */
    private static boolean nullTolerant(Pred atom) {
        return switch (atom) {
            case Pred.Cmp c -> (c.nullSafe() && !value(c.left()) && !value(c.right())) || nullTolerant(c.left()) || nullTolerant(c.right());
            case Pred.IsNull n -> nullTolerant(n.operand());
            case Pred.Truth t -> nullTolerant(t.operand());
            case Pred.In in -> nullTolerant(in.value());
            case Pred.Like l -> nullTolerant(l.value());
            default -> true;
        };
    }

    /** A value computed in Java or written in the lambda (not an entity value). */
    private static boolean value(Expr e) {
        return e instanceof Expr.Host || e instanceof Expr.Const;
    }

    /**
     * A database function can give a value for NULL. The standard functions made from {@code String} methods and
     * casts give NULL, except {@code concat} and the texts of {@code replace} (Oracle reads NULL as an empty text there).
     */
    private static boolean nullTolerant(Expr.Func f) {
        if (!f.builtin() || f.key().equals("concat")) return true;
        if (f.key().equals("replace") && f.args().stream().skip(1).anyMatch(a -> !value(a))) return true;
        return f.args().stream().anyMatch(JoinPlanner::nullTolerant);
    }

    private static boolean nullTolerant(Expr e) {
        return switch (e) {
            case Expr.Coalesce c -> true;
            case Expr.Func f -> nullTolerant(f);
            case Expr.Case c -> true;
            case Expr.Arith a -> nullTolerant(a.left()) || nullTolerant(a.right());
            case Expr.Neg n -> nullTolerant(n.operand());
            default -> false;
        };
    }

    // ------------------------------------------------------------------ helpers

    private static boolean startsWith(List<String> path, List<String> prefix) {
        return path.size() >= prefix.size() && path.subList(0, prefix.size()).equals(prefix);
    }

    /** Every column of a condition, also in the arguments of functions. */
    private static List<Expr.Column> columns(Pred p) {
        List<Expr.Column> out = new ArrayList<>();
        collect(p, out, false);
        return out;
    }

    /** The columns that Java reads on every row: without the parts after {@code &&}, {@code ||} and the branches of a ternary. */
    private static void alwaysRead(Pred p, List<Expr.Column> out) {
        collect(p, out, true);
    }

    private static void collect(Pred p, List<Expr.Column> out, boolean always) {
        switch (p) {
            case Pred.And a -> (always ? a.items().subList(0, 1) : a.items()).forEach(i -> collect(i, out, always));
            case Pred.Or o -> (always ? o.items().subList(0, 1) : o.items()).forEach(i -> collect(i, out, always));
            case Pred.Not n -> collect(n.operand(), out, always);
            case Pred.Bool b -> { }
            case Pred.Cmp c -> {
                collect(c.left(), out, always);
                collect(c.right(), out, always);
            }
            case Pred.IsNull n -> collect(n.operand(), out, always);
            case Pred.Truth t -> collect(t.operand(), out, always);
            case Pred.In in -> collect(in.value(), out, always);
            case Pred.Like l -> collect(l.value(), out, always);
        }
    }

    /**
     * Collects the columns of a value. The switch has no {@code default}, so a new kind of value cannot be forgotten.
     *
     * @param e      a normalized value
     * @param out    the list to fill
     * @param always {@code true} for only the columns that Java reads on every row
     */
    private static void collect(Expr e, List<Expr.Column> out, boolean always) {
        switch (e) {
            case Expr.Column c -> out.add(c);
            case Expr.Arith a -> {
                collect(a.left(), out, always);
                collect(a.right(), out, always);
            }
            case Expr.Neg n -> collect(n.operand(), out, always);
            case Expr.Coalesce c -> {
                collect(c.first(), out, always);
                collect(c.second(), out, always);
            }
            case Expr.Case c -> {
                for (Pred p : always ? c.conds().subList(0, 1) : c.conds()) collect(p, out, always);
                if (!always) {
                    c.values().forEach(v -> collect(v, out, false));
                    collect(c.otherwise(), out, false);
                }
            }
            case Expr.Func f -> f.args().forEach(x -> collect(x, out, always));
            case Expr.Aggregate a -> {
                if (a.arg() != null) collect(a.arg(), out, always);
            }
            case Expr.Window w -> w.exprs().forEach(x -> collect(x, out, always));
            case Expr.Convert c -> collect(c.operand(), out, always);
            case Expr.SafeNav n -> collect(n.value(), out, always);
            // a subquery has its own joins (an outer association path is refused in it); the rest has no column
            case Expr.Subquery q -> { }
            case Expr.Param p -> { }
            case Expr.Captured c -> { }
            case Expr.Const c -> { }
            case Expr.Host h -> { }
            case Expr.Root x -> { }
            case Expr.Invoke i -> { }
            case Expr.GetField f -> { }
            case Expr.CmpResult c -> { }
            case Expr.NewObject n -> { }
            case Expr.ArrayLength a -> { }
            case Expr.ArrayOf a -> { }
            case Expr.Lambda l -> { }
            case Expr.Choose c -> { }
        }
    }
}
