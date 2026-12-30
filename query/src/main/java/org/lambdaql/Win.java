package org.lambdaql;

import org.lambdaql.i18n.LqlMessage;
import org.lambdaql.query.SortKeys;

/**
 * Window functions for {@code select} lambdas (ROADMAP D96): a rank, a running total, or a value of the whole group next
 * to each row. The rows are not grouped together.
 * <p>
 * First name the window ({@link #partitionBy}, {@link #orderBy} or {@link #all}), then the function. The keys of the
 * order are written as in {@code orderBy}: {@code desc(o.getPrice()).asc(o.getId())}.
 * <p>
 * The methods are only <b>markers</b>: lambdaQL reads the calls from the lambda bytecode and never runs the lambda.
 * Calling them anywhere else throws {@link IllegalStateException}. A window function is a select value only. For a
 * condition on it, select it into a record and query those rows with {@code qb.from(rows)}.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
 * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="rank"}
 */
public final class Win {

    private Win() {
    }

    private static IllegalStateException outside() {
        return new IllegalStateException(LqlMessage.PLACEHOLDER_CALLED.format("Win"));
    }

    /**
     * {@code partition by}: each different value of the keys has its own window.
     *
     * @param keys values of the entity
     * @return the window; add an order, or call a function
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
     * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="rank"}
     */
    public static Partition partitionBy(Object... keys) {
        throw outside();
    }

    /**
     * {@code order by} without a partition: all rows of the query are one window with an order.
     *
     * @param order the keys, for example {@code desc(o.getPrice()).asc(o.getId())}
     * @return the window with its order
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
     * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="row-number"}
     */
    public static Ordered orderBy(SortKeys order) {
        throw outside();
    }

    /**
     * {@code over ()}: all rows of the query are one window without an order.
     *
     * @return the window
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
     * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="share"}
     */
    public static Over all() {
        throw outside();
    }

    /**
     * The functions of every window. With an order, the window of a row ends at that row and the rows with the same
     * order keys, so {@code sum} is a running total. Without an order, it is the whole partition.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
     * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="running"}
     */
    public interface Over {

        /**
         * {@code count(*) over (...)}: the number of rows of the window.
         *
         * @return a placeholder
         *
         * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
         * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="share"}
         */
        long count();

        /**
         * {@code count(x) over (...)}: the number of rows of the window where {@code x} is not NULL.
         *
         * @param x a value of the entity
         * @return a placeholder
         *
         * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
         * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="share"}
         */
        long count(Object x);

        /**
         * {@code sum(x) over (...)}: the sum of the window, or NULL when every {@code x} is NULL.
         *
         * @param x   a number
         * @param <N> the number type
         * @return a placeholder
         *
         * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
         * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="running"}
         */
        <N extends Number> N sum(N x);

        /**
         * {@code avg(x) over (...)}: the average of the window, or NULL when every {@code x} is NULL.
         *
         * @param x a number
         * @return a placeholder
         *
         * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
         * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="share"}
         */
        Double avg(Number x);

        /**
         * {@code min(x) over (...)}: the smallest value of the window.
         *
         * @param x   a value of the entity
         * @param <R> the value type
         * @return a placeholder
         *
         * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
         * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="share"}
         */
        <R extends Comparable<?>> R min(R x);

        /**
         * {@code max(x) over (...)}: the largest value of the window.
         *
         * @param x   a value of the entity
         * @param <R> the value type
         * @return a placeholder
         *
         * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
         * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="share"}
         */
        <R extends Comparable<?>> R max(R x);
    }

    /**
     * A window with a partition and no order yet.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
     * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="rank"}
     */
    public interface Partition extends Over {

        /**
         * {@code order by} in each partition.
         *
         * @param order the keys, for example {@code desc(o.getPrice()).asc(o.getId())}
         * @return the window with its order
         *
         * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
         * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="rank"}
         */
        Ordered orderBy(SortKeys order);
    }

    /**
     * A window with an order. The rank functions need one, so they are only here.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
     * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="rank"}
     */
    public interface Ordered extends Over {

        /**
         * {@code row_number()}: 1, 2, 3 ... in the order. Rows with the same keys get different numbers in no fixed order;
         * add a unique key such as the id.
         *
         * @return a placeholder
         *
         * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
         * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="row-number"}
         */
        long rowNumber();

        /**
         * {@code rank()}: rows with the same keys have the same rank, and the next rank is skipped (1, 1, 3).
         *
         * @return a placeholder
         *
         * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
         * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="rank"}
         */
        long rank();

        /**
         * {@code dense_rank()}: rows with the same keys have the same rank, and no rank is skipped (1, 1, 2).
         *
         * @return a placeholder
         *
         * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/WindowFunctionTest.java">WindowFunctionTest</a>):
         * {@snippet class="org.lambdaql.query.WindowFunctionTest" region="rank"}
         */
        long denseRank();
    }
}
