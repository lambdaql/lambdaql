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
    private final RowInfo info;

    /**
     * What a row type gives a derived table, found once per class (reflection is slow): the descriptor of its main
     * constructor, the column names in order, and the select of all its columns.
     *
     * <p>Example: for {@code record Row(Long id, double price)}, the constructor {@code (Ljava/lang/Long;D)V}, the names
     * {@code [id, price]} and the select {@code e0.id, e0.price} built into {@code Row}.
     *
     * @param constructor the descriptor of the main constructor
     * @param names       the column names, in the order of the main constructor
     * @param projection  the select of all columns, built into the row type; null when the class has more fields
     *                    than its main constructor has parameters (made when it is read, see {@link #rowProjection})
     */
    private record RowInfo(String constructor, List<String> names, SelectReader.Projection projection) {
    }

    /**
     * The row information of each record or Kotlin data class. A {@code ClassValue}, so it goes away with the class;
     * used only for classes that {@link org.lambdaql.engine.sem.ClassCaches#mayKeep} allows.
     */
    private static final ClassValue<RowInfo> ROWS = new ClassValue<>() {
        @Override
        protected RowInfo computeValue(Class<?> row) {
            return rowInfo(row);
        }
    };

    /** Finds the row information of a record or Kotlin class (the value of {@link #ROWS}). */
    private static RowInfo rowInfo(Class<?> row) {
        Constructor<?> ctor = constructor(row);
        List<String> names = columnNames(row);
        // a Kotlin class with more fields than constructor parameters has no select of all columns yet; it is made
        // (and fails) when the whole row is read, as before
        SelectReader.Projection all = names.size() == ctor.getParameterCount() ? projection(row, ctor, names) : null;
        return new RowInfo(Type.getConstructorDescriptor(ctor), names, all);
    }

    /** Whether a class is a Kotlin class (it has {@code kotlin.Metadata}), found once per class. */
    private static final ClassValue<Boolean> KOTLIN_DATA = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> c) {
            return isKotlinData(c);
        }
    };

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
        if (row == null || !(row.isRecord() || KOTLIN_DATA.get(row))) {
            throw LqlMessage.DERIVED_ROW_TYPE.exception(row == null ? "a single value" : row.getName());
        }
        if (inner.selectsEntity()) {
            // a column of a derived table is a value: an entity (select((o, c) -> new Row(o, c)), D70) cannot be one
            throw LqlMessage.DERIVED_ENTITY_COLUMN.exception(row.getName());
        }
        // the columns get the names of the row's main constructor, in order; another constructor can have another order
        RowInfo info = org.lambdaql.engine.sem.ClassCaches.mayKeep(row) ? ROWS.get(row) : rowInfo(row);
        if (!info.constructor().equals(inner.rowConstructor())) throw LqlMessage.DERIVED_CONSTRUCTOR.exception(row.getName());
        this.rowType = row;
        this.info = info;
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
        List<String> names = info.names();
        return union != null ? union.render(outer, names) : inner.renderInner(outer.nested(), names);
    }

    /** The source of a join with this derived table or CTE (ROADMAP D44 extension). */
    HqlRenderer.JoinSource joinSource() {
        return this::table;
    }

    /** The select of all row columns, built into the row type; the same object on every call for one row type. */
    SelectReader.Projection rowProjection() {
        return info.projection() != null ? info.projection() : projection(rowType, constructor(rowType), info.names());
    }

    /** The select of the given columns, built into the row type with its main constructor. */
    private static SelectReader.Projection projection(Class<?> row, Constructor<?> ctor, List<String> names) {
        Class<?>[] types = ctor.getParameterTypes();
        List<Expr> columns = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            columns.add(new Expr.Column(0, List.of(names.get(i)), List.of(false), box(types[i]), false, false));
        }
        return new SelectReader.Projection(columns, Type.getInternalName(row), Type.getConstructorDescriptor(ctor));
    }

    private static List<String> columnNames(Class<?> row) {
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
