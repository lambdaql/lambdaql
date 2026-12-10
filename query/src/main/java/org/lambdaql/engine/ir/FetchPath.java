package org.lambdaql.engine.ir;

import java.util.List;

/**
 * One association path read from a {@code fetch} lambda (ROADMAP D87): {@code o -> o.getCustomer()} gives
 * {@code FetchPath(0, [customer], false)}, and {@code o -> o.getCustomer().getOrders()} gives
 * {@code FetchPath(0, [customer, orders], true)}. Every part before the last is a to-one association; the last part is a
 * to-one association or a collection.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/FetchQueryTest.java">FetchQueryTest</a>):
 * {@snippet class="org.lambdaql.query.FetchQueryTest" region="fetch-path"}
 *
 * @param root       which entity parameter of the lambda the path starts at (0 = main entity)
 * @param names      property names from the root, for example {@code [customer, orders]}
 * @param collection {@code true} if the last part is a collection ({@code @OneToMany}, {@code @ManyToMany} (not
 *                   tested), {@code @ElementCollection})
 */
public record FetchPath(int root, List<String> names, boolean collection) {

    /** Makes an unmodifiable copy of the names. */
    public FetchPath {
        names = List.copyOf(names);
    }

    /**
     * Returns the path as text, for messages and logs.
     *
     * <p>Example: {@code FetchPath(0, [customer, orders], true)} gives {@code root0.customer.orders}.
     *
     * @return the root and the names joined with dots
     */
    @Override
    public String toString() {
        return "root" + root + "." + String.join(".", names);
    }
}
