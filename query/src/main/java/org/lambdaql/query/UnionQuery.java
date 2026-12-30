package org.lambdaql.query;

import org.lambdaql.engine.ir.Expr;
import org.lambdaql.engine.render.HqlRenderer;
import org.lambdaql.i18n.LqlMessage;
import org.objectweb.asm.Type;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.SequencedSet;

/**
 * The rows of two or more value queries together: {@code union all} or {@code union} (ROADMAP D97). Made with
 * {@link ValueQuery#unionAll} and {@link ValueQuery#union}. Every query must build the same row type.
 * <p>
 * To sort, filter or page the rows, query them with {@link Queries#from(UnionQuery)}. Without {@code orderBy} there, the
 * order of the rows is not fixed.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/UnionQueryTest.java">UnionQueryTest</a>):
 * {@snippet class="org.lambdaql.query.UnionQueryTest" region="union-all"}
 *
 * @param <R> the row type
 */
public final class UnionQuery<R> {

    private final List<ValueQuery<R>> parts;
    /** The operator before each part after the first one: {@code union all} or {@code union}. */
    private final List<String> operators;

    UnionQuery(List<ValueQuery<R>> parts, List<String> operators) {
        this.parts = List.copyOf(parts);
        this.operators = List.copyOf(operators);
        ValueQuery<R> first = parts.getFirst(), last = parts.getLast();
        for (ValueQuery<R> p : List.of(first, last)) {
            if (p.selectsAnyEntity()) throw LqlMessage.DERIVED_ENTITY_COLUMN.exception(p.rowClass() == null ? "Object" : p.rowClass().getName());
        }
        if (first.rowClass() != last.rowClass() || !java.util.Objects.equals(first.rowConstructor(), last.rowConstructor())) {
            throw LqlMessage.UNION_DIFFERENT_ROWS.exception(name(first), name(last));
        }
    }

    private static String name(ValueQuery<?> q) {
        return q.rowClass() == null ? "one value" : q.rowClass().getName() + q.rowConstructor();
    }

    private UnionQuery<R> with(String operator, ValueQuery<R> other) {
        List<ValueQuery<R>> p = new ArrayList<>(parts);
        p.add(other);
        List<String> o = new ArrayList<>(operators);
        o.add(operator);
        return new UnionQuery<>(p, o);
    }

    /**
     * Adds the rows of one more query with {@code union all}: rows that repeat stay.
     *
     * @param other a query with the same row type
     * @return the rows of all queries
     * @throws org.lambdaql.exception.LambdaQLException {@code LQL-3082} if the row type or its constructor is different
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/UnionQueryTest.java">UnionQueryTest</a>):
     * {@snippet class="org.lambdaql.query.UnionQueryTest" region="union-three"}
     */
    public UnionQuery<R> unionAll(ValueQuery<R> other) {
        return with("union all", other);
    }

    /**
     * Adds the rows of one more query with {@code union}: rows that repeat are written once. This is for all rows before
     * it too, as in SQL.
     *
     * @param other a query with the same row type
     * @return the rows of all queries without repeats
     * @throws org.lambdaql.exception.LambdaQLException {@code LQL-3082} if the row type or its constructor is different
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/UnionQueryTest.java">UnionQueryTest</a>):
     * {@snippet class="org.lambdaql.query.UnionQueryTest" region="union-three"}
     */
    public UnionQuery<R> union(ValueQuery<R> other) {
        return with("union", other);
    }

    /**
     * Renders the query without running it.
     *
     * @return the HQL and its parameters
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/UnionQueryTest.java">UnionQueryTest</a>):
     * {@snippet class="org.lambdaql.query.UnionQueryTest" region="union-all"}
     */
    public RenderedQuery toHql() {
        HqlRenderer outer = new HqlRenderer(parts.getFirst().context().model(), parts.getFirst().entityLoader());
        return outer.statement(render(outer, List.of()));
    }

    /**
     * Writes the queries with their operators. They share the parameters of the outer statement.
     *
     * @param outer the renderer of the statement
     * @param names the column names of the first query, or an empty list without names
     * @return for example {@code select ... union all select ...}
     */
    String render(HqlRenderer outer, List<String> names) {
        List<Type> casts = casts();
        StringBuilder hql = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) hql.append(' ').append(operators.get(i - 1)).append(' ');
            String text = parts.get(i).renderInner(outer.nested(), names, casts);
            hql.append(parts.get(i).ordered() ? "(" + text + ")" : text);
        }
        return hql.toString();
    }

    /**
     * The type that a column needs in every query, or null when the queries agree. Hibernate refuses a union with a
     * {@code Long} column in one query and an {@code Integer} column in the other, although Java accepts both for a
     * {@code long} parameter; a NULL constant has no type at all.
     */
    private List<Type> casts() {
        List<Type> out = new ArrayList<>();
        Type[] target = parts.getFirst().rowConstructor() == null ? null : Type.getArgumentTypes(parts.getFirst().rowConstructor());
        for (int i = 0; i < parts.getFirst().selected().size(); i++) {
            int column = i;
            List<Type> types = parts.stream().map(p -> sqlType(p.selected().get(column))).distinct().toList();
            Type known = types.stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
            out.add(types.size() == 1 ? null : target != null ? box(target[i]) : known);
        }
        return out;
    }

    /** The type that Hibernate gives a selected value, or null for the NULL constant. */
    private static Type sqlType(Expr e) {
        if (e instanceof Expr.Const c && c.value() == null) return null;
        Type t = box(e.type());
        boolean sum = e instanceof Expr.Aggregate a && a.fn() == Expr.Aggregate.Fn.SUM || e instanceof Expr.Window w && w.fn().equals("sum");
        // sum(int column) is a Long in Hibernate
        return sum && List.of("java.lang.Integer", "java.lang.Short", "java.lang.Byte").contains(t.getClassName()) ? Type.getType(Long.class) : t;
    }

    private static Type box(Type t) {
        return switch (t.getSort()) {
            case Type.INT -> Type.getType(Integer.class);
            case Type.LONG -> Type.getType(Long.class);
            case Type.DOUBLE -> Type.getType(Double.class);
            case Type.FLOAT -> Type.getType(Float.class);
            case Type.SHORT -> Type.getType(Short.class);
            case Type.BYTE -> Type.getType(Byte.class);
            case Type.BOOLEAN -> Type.getType(Boolean.class);
            default -> t;
        };
    }

    /**
     * Runs the query.
     *
     * @return the rows of all queries; the order is not fixed
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/UnionQueryTest.java">UnionQueryTest</a>):
     * {@snippet class="org.lambdaql.query.UnionQueryTest" region="union-all"}
     */
    public List<R> toList() {
        return parts.getFirst().build(toHql());
    }

    /**
     * Runs the query and gives different rows only.
     *
     * @return the rows without repeats
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/UnionQueryTest.java">UnionQueryTest</a>):
     * {@snippet class="org.lambdaql.query.UnionQueryTest" region="union-all"}
     */
    public SequencedSet<R> toSet() {
        return new LinkedHashSet<>(toList());
    }

    /** The first query: it has the row type and the context. Not public API. */
    ValueQuery<R> first() {
        return parts.getFirst();
    }
}
