package org.lambdaql.query;

import org.lambdaql.i18n.LqlMessage;
import org.lambdaql.engine.ir.Expr;
import org.lambdaql.engine.sem.HostEvaluator;
import org.lambdaql.engine.sem.SelectReader;
import org.objectweb.asm.Type;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;

/** Builds result objects from selected columns: the constructor is called in Java (rule J2). Not public API. */
final class Projector {

    private final SelectReader.Projection projection;
    private final Constructor<?> constructor;
    private final Class<?>[] types;
    /** {@link #types} with primitives as their wrapper classes. */
    private final Class<?>[] boxed;
    /** The number class of one selected aggregate; null for other values. */
    private final Class<?> single;

    Projector(SelectReader.Projection projection, ClassLoader loader) {
        this.projection = projection;
        if (!projection.constructs()) {
            this.constructor = null;
            this.types = null;
            this.boxed = null;
            Expr value = projection.columns().get(0);
            this.single = value instanceof Expr.Aggregate || value instanceof Expr.Window ? classOf(value.type()) : null;
            return;
        }
        this.single = null;
        try {
            Class<?> type = Class.forName(projection.className().replace('/', '.'), false, loader);
            Type[] args = Type.getArgumentTypes(projection.constructor());
            types = new Class<?>[args.length];
            for (int i = 0; i < args.length; i++) types[i] = classOf(args[i], loader);
            constructor = type.getDeclaredConstructor(types);
            constructor.trySetAccessible();
            boxed = new Class<?>[types.length];
            for (int i = 0; i < types.length; i++) boxed[i] = box(types[i]);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(LqlMessage.RESULT_CONSTRUCTOR_NOT_FOUND.format(projection.className() + projection.constructor()), e);
        }
    }

    /**
     * The class that this projector builds for each row (a record, Kotlin data class or DTO), or {@code null} when it
     * selects one value. Found once when the projector is made.
     *
     * <p>Example: {@code Row.class} for {@code select(o -> new Row(o.getId(), o.getPrice()))}.
     *
     * @return the built class, or {@code null}
     */
    Class<?> rowClass() {
        return constructor == null ? null : constructor.getDeclaringClass();
    }

    List<Object> build(List<?> rows) {
        List<Object> out = new ArrayList<>(rows.size());
        for (Object row : rows) out.add(build(row));
        return out;
    }

    /** Builds the value of one row (the row itself when nothing is constructed). */
    Object build(Object row) {
        if (constructor == null) {
            // sum(int column) is a Long in Hibernate, but the lambda says Integer
            return single == null ? row : HostEvaluator.convert(row, single);
        }
        Object[] values = row instanceof Object[] a ? a : new Object[]{row};
        // Most values need no change, so Hibernate's row array is passed as it is (newInstance does not keep it and it
        // is not changed). A copy is made only when a value changes. A new array for every row was 9% of a grouped
        // query's allocation (profile, 2027-01-01).
        Object[] args = values;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == null && types[i].isPrimitive()) {
                throw new IllegalStateException(LqlMessage.NULL_INTO_PRIMITIVE.format(i + 1, constructor));
            }
            Object v = HostEvaluator.convert(values[i], boxed[i]);
            if (v != values[i]) {
                if (args == values) args = values.clone();
                args[i] = v;
            }
        }
        try {
            return constructor.newInstance(args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(LqlMessage.RESULT_OBJECT_FAILED.format(constructor), e);
        }
    }

    /** The wrapper class of a number type, or null for another type. */
    private static Class<?> classOf(Type t) {
        return switch (t.getSort() == Type.OBJECT ? t.getClassName() : box(t)) {
            case "java.lang.Integer" -> Integer.class;
            case "java.lang.Long" -> Long.class;
            case "java.lang.Short" -> Short.class;
            case "java.lang.Byte" -> Byte.class;
            case "java.lang.Double" -> Double.class;
            case "java.lang.Float" -> Float.class;
            case "java.math.BigDecimal" -> java.math.BigDecimal.class;
            case "java.math.BigInteger" -> java.math.BigInteger.class;
            default -> null;
        };
    }

    private static String box(Type t) {
        return switch (t.getSort()) {
            case Type.INT -> "java.lang.Integer";
            case Type.LONG -> "java.lang.Long";
            case Type.SHORT -> "java.lang.Short";
            case Type.BYTE -> "java.lang.Byte";
            case Type.DOUBLE -> "java.lang.Double";
            case Type.FLOAT -> "java.lang.Float";
            default -> "";
        };
    }

    private static Class<?> classOf(Type t, ClassLoader loader) throws ClassNotFoundException {
        return switch (t.getSort()) {
            case Type.BOOLEAN -> boolean.class;
            case Type.CHAR -> char.class;
            case Type.BYTE -> byte.class;
            case Type.SHORT -> short.class;
            case Type.INT -> int.class;
            case Type.FLOAT -> float.class;
            case Type.LONG -> long.class;
            case Type.DOUBLE -> double.class;
            case Type.ARRAY -> Class.forName(t.getDescriptor().replace('/', '.'), false, loader);
            default -> Class.forName(t.getClassName(), false, loader);
        };
    }

    private static Class<?> box(Class<?> c) {
        if (!c.isPrimitive()) return c;
        if (c == int.class) return Integer.class;
        if (c == long.class) return Long.class;
        if (c == double.class) return Double.class;
        if (c == float.class) return Float.class;
        if (c == short.class) return Short.class;
        if (c == byte.class) return Byte.class;
        if (c == boolean.class) return Boolean.class;
        return Character.class;
    }
}
