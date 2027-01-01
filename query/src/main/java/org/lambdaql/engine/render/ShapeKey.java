package org.lambdaql.engine.render;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * The shape of one query for the HQL shape cache: everything the HQL text depends on, except the captured values.
 * Two calls with equal keys give the same text when their captured values lead to the same decisions
 * ({@link RenderTemplate}).
 *
 * <p>A key has two kinds of parts:
 * <ul>
 *   <li>a node ({@link Builder#node}): an analysis result of a lambda, such as a condition or a sort key. The analysis
 *       cache gives the same object on every call, so it is compared by identity ({@code ==}), which is fast and
 *       never looks into the node.</li>
 *   <li>a value ({@link Builder#value}): a class, a flag, a string or a list of them, compared with {@code equals}.</li>
 * </ul>
 * The hash is computed once, when the key is built.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/HqlShapeCacheTest.java">HqlShapeCacheTest</a>):
 * {@snippet class="org.lambdaql.query.HqlShapeCacheTest" region="shape-cache"}
 * Both calls of {@code byPrice} have the key {@code ("select", Order, where node)}, so the second call reuses the text.
 */
public final class ShapeKey {

    private final Object[] parts;
    private final boolean[] nodes;
    private final int hash;

    private ShapeKey(Object[] parts, boolean[] nodes) {
        this.parts = parts;
        this.nodes = nodes;
        int h = 1;
        for (int i = 0; i < parts.length; i++) {
            h = 31 * h + (nodes[i] ? System.identityHashCode(parts[i]) : Objects.hashCode(parts[i]));
        }
        this.hash = h;
    }

    /**
     * Starts a key.
     *
     * <p>Example: {@code ShapeKey.builder("select", Order.class).node(where.pred()).build()}.
     *
     * @param kind the kind of statement: {@code select}, {@code count}, {@code countAll}, {@code exists} or
     *             {@code values}
     * @param root the main entity class
     * @return a builder with these two values
     */
    static Builder builder(String kind, Class<?> root) {
        return new Builder().value(kind).value(root);
    }

    /**
     * Tells whether all lambda classes have the same defining class loader. The cache keeps the entries of a query under
     * the class of its first lambda; an entry must not hold nodes of a class from another loader, or that loader could
     * never be unloaded. Not public API.
     *
     * <p>Example: {@code sameLoader(List.of(String.class, MyTest.class))} is {@code false} ({@code String} comes from
     * the boot loader); two classes of the same application give {@code true}.
     *
     * @param lambdas the lambda classes of one query
     * @return {@code true} when every class has the same loader as the first one (also for an empty list)
     */
    public static boolean sameLoader(List<Class<?>> lambdas) {
        if (lambdas.isEmpty()) return true;
        ClassLoader first = lambdas.get(0).getClassLoader();
        for (Class<?> c : lambdas) {
            if (c.getClassLoader() != first) return false;
        }
        return true;
    }

    /**
     * Compares two keys: nodes by identity, values with {@code equals}.
     *
     * <p>Example: two keys built from the same analysis nodes and the same values are equal.
     *
     * @param o the other object
     * @return {@code true} for an equal key
     */
    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ShapeKey k) || k.hash != hash || k.parts.length != parts.length) return false;
        for (int i = 0; i < parts.length; i++) {
            if (nodes[i] != k.nodes[i]) return false;
            if (nodes[i] ? parts[i] != k.parts[i] : !Objects.equals(parts[i], k.parts[i])) return false;
        }
        return true;
    }

    /**
     * Returns the hash computed when the key was built.
     *
     * <p>Example: two equal keys give the same number.
     *
     * @return the hash
     */
    @Override
    public int hashCode() {
        return hash;
    }

    /**
     * Shows the parts, for debugging.
     *
     * <p>Example: {@code ShapeKey[select, class Order, #Cmp@1b2c3d]}.
     *
     * @return the text
     */
    @Override
    public String toString() {
        StringBuilder out = new StringBuilder("ShapeKey[");
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) out.append(", ");
            if (nodes[i]) {
                out.append('#').append(parts[i] == null ? "null" : parts[i].getClass().getSimpleName())
                        .append('@').append(Integer.toHexString(System.identityHashCode(parts[i])));
            } else {
                out.append(parts[i]);
            }
        }
        return out.append(']').toString();
    }

    /**
     * Collects the parts of a key in order.
     *
     * <p>Example: {@code ShapeKey.builder("count", Order.class).value(false).node(pred).build()}.
     */
    static final class Builder {
        private Object[] parts = new Object[16];
        private boolean[] nodes = new boolean[16];
        private int size;

        private Builder() {
        }

        /**
         * Adds an analysis node, compared by identity.
         *
         * <p>Example: {@code node(where.pred())}.
         *
         * @param node the node, may be null
         * @return this builder
         */
        Builder node(Object node) {
            return add(node, true);
        }

        /**
         * Adds a value, compared with {@code equals}.
         *
         * <p>Example: {@code value(Customer.class)}, {@code value(true)}.
         *
         * @param value the value, may be null
         * @return this builder
         */
        Builder value(Object value) {
            return add(value, false);
        }

        /** Adds one part; the arrays grow by doubling. */
        private Builder add(Object part, boolean node) {
            if (size == parts.length) {
                parts = Arrays.copyOf(parts, size * 2);
                nodes = Arrays.copyOf(nodes, size * 2);
            }
            parts[size] = part;
            nodes[size++] = node;
            return this;
        }

        /**
         * Makes the key.
         *
         * <p>Example: {@code builder("select", Order.class).build()}.
         *
         * @return the key
         */
        ShapeKey build() {
            return new ShapeKey(Arrays.copyOf(parts, size), Arrays.copyOf(nodes, size));
        }
    }
}
