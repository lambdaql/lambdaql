package org.lambdaql.query;

import org.lambdaql.engine.ir.Expr;
import org.lambdaql.engine.render.HqlRenderer;
import org.lambdaql.engine.sem.SelectReader;
import org.lambdaql.i18n.LqlMessage;
import org.objectweb.asm.Type;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The inner query of a derived table or CTE (ROADMAP M8-2, J5, J6). Not public API. */
final class DerivedSource {

    private final ValueQuery<?> inner;
    /** The union to read, or null for one query; then {@code inner} is its first query. */
    private final UnionQuery<?> union;
    private final String cteName;
    final Class<?> rowType;

    DerivedSource(ValueQuery<?> inner, String cteName) {
        this(inner, null, cteName);
    }

    DerivedSource(UnionQuery<?> union, String cteName) {
        this(union.first(), union, cteName);
    }

    private DerivedSource(ValueQuery<?> inner, UnionQuery<?> union, String cteName) {
        this.inner = inner;
        this.union = union;
        this.cteName = cteName;
        Class<?> row = inner.rowClass();
        if (row == null || !(row.isRecord() || isKotlinData(row))) {
            throw LqlMessage.DERIVED_ROW_TYPE.exception(row == null ? "a single value" : row.getName());
        }
        if (inner.selectsEntity()) {
            // a column of a derived table is a value: an entity (select((o, c) -> new Row(o, c)), D70) cannot be one
            throw LqlMessage.DERIVED_ENTITY_COLUMN.exception(row.getName());
        }
        // the columns get the names of the row's main constructor, in order; another constructor can have another order
        String main = Type.getConstructorDescriptor(constructor(row));
        if (!main.equals(inner.rowConstructor())) throw LqlMessage.DERIVED_CONSTRUCTOR.exception(row.getName());
        this.rowType = row;
        inner.context().registerRow(row);
    }

    /** Writes the inner query into the outer renderer: {@code from (select ...) e0} or {@code with t as (...)}. */
    void apply(HqlRenderer outer) {
        outer.withSource(table(outer));
    }

    /** The table text: {@code (select ...)}, or the name of the CTE that it adds to the statement. */
    String table(HqlRenderer outer) {
        // a CTE is written once per statement, however often it is read (the same Cte object)
        // On H2, Hibernate writes a CTE inside a derived table again with its own rewriting, and a union in it then loses
        // its conditions (measured: 6 rows instead of 4). The same query as a derived table has the right rows everywhere.
        boolean inline = union != null && outer.inner();
        if (cteName != null && !inline) return outer.addCte(this, cteName, () -> body(outer));
        return "(" + body(outer) + ")";
    }

    private String body(HqlRenderer outer) {
        List<String> names = columnNames(rowType);
        return union != null ? union.render(outer, names) : inner.renderInner(outer.nested(), names);
    }

    /** The source of a join with this derived table or CTE (ROADMAP D44 extension). */
    HqlRenderer.JoinSource joinSource() {
        return this::table;
    }

    /** The select of all row columns, built into the row type. */
    SelectReader.Projection rowProjection() {
        List<Expr> columns = new ArrayList<>();
        Constructor<?> ctor = constructor(rowType);
        Class<?>[] types = ctor.getParameterTypes();
        List<String> names = columnNames(rowType);
        for (int i = 0; i < names.size(); i++) {
            columns.add(new Expr.Column(0, List.of(names.get(i)), List.of(false), box(types[i]), false, false));
        }
        return new SelectReader.Projection(columns, Type.getInternalName(rowType), Type.getConstructorDescriptor(ctor));
    }

    static List<String> columnNames(Class<?> row) {
        if (row.isRecord()) return Arrays.stream(row.getRecordComponents()).map(RecordComponent::getName).toList();
        return Arrays.stream(row.getDeclaredFields()).filter(f -> !Modifier.isStatic(f.getModifiers())).map(Field::getName).toList();
    }

    private static Constructor<?> constructor(Class<?> row) {
        if (row.isRecord()) {
            try {
                return row.getDeclaredConstructor(Arrays.stream(row.getRecordComponents()).map(RecordComponent::getType).toArray(Class<?>[]::new));
            } catch (NoSuchMethodException e) {
                throw new IllegalStateException(LqlMessage.RESULT_CONSTRUCTOR_NOT_FOUND.format(row.getName()), e);
            }
        }
        Constructor<?> best = null;
        for (Constructor<?> c : row.getDeclaredConstructors()) {
            if (!c.isSynthetic() && (best == null || c.getParameterCount() > best.getParameterCount())) best = c;
        }
        return best;
    }

    private static boolean isKotlinData(Class<?> c) {
        for (var a : c.getAnnotations()) if (a.annotationType().getName().equals("kotlin.Metadata")) return true;
        return false;
    }

    private static Class<?> box(Class<?> c) {
        if (!c.isPrimitive()) return c;
        if (c == int.class) return Integer.class;
        if (c == long.class) return Long.class;
        if (c == double.class) return Double.class;
        if (c == boolean.class) return Boolean.class;
        return c;
    }
}
