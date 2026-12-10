package org.lambdaql.query;

import java.util.Objects;

/**
 * The options of a transaction opened by lambdaQL (ROADMAP D88): the isolation level and read-only.
 * The object cannot be changed: each method returns a new object, so one object can be kept in a constant and
 * shared.
 * <p>
 * In a read-only transaction, UPDATE, INSERT, DELETE and upsert fail with {@code LQL-4058} before any SQL is sent,
 * in every mode. Procedure and function calls are not checked: lambdaQL cannot know what they change.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TxQueryBuilderStateTest.java">TxQueryBuilderStateTest</a>):
 * {@snippet class="org.lambdaql.query.TxQueryBuilderStateTest" region="tx-options"}
 */
public final class TxOptions {

    private static final TxOptions DEFAULT = new TxOptions(null, false);

    private final Isolation isolationLevel;
    private final boolean readOnly;

    private TxOptions(Isolation isolationLevel, boolean readOnly) {
        this.isolationLevel = isolationLevel;
        this.readOnly = readOnly;
    }

    /**
     * Returns the default options: the default isolation level of the database, and not read-only.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TxQueryBuilderStateTest.java">TxQueryBuilderStateTest</a>):
     * {@snippet class="org.lambdaql.query.TxQueryBuilderStateTest" region="tx-options"}
     *
     * @return the default options
     */
    public static TxOptions of() {
        return DEFAULT;
    }

    /**
     * Returns options with the given isolation level and the other options of this object.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TxQueryBuilderStateTest.java">TxQueryBuilderStateTest</a>):
     * {@snippet class="org.lambdaql.query.TxQueryBuilderStateTest" region="tx-options"}
     *
     * @param level the isolation level
     * @return new options; this object is not changed
     * @throws NullPointerException if {@code level} is null
     */
    public TxOptions isolation(Isolation level) {
        return new TxOptions(Objects.requireNonNull(level, "level"), readOnly);
    }

    /**
     * Returns read-only options with the other options of this object.
     * UPDATE, INSERT, DELETE and upsert in the transaction then fail with {@code LQL-4058} before any SQL is sent.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TxQueryBuilderStateTest.java">TxQueryBuilderStateTest</a>):
     * {@snippet class="org.lambdaql.query.TxQueryBuilderStateTest" region="read-only-dml"}
     *
     * @return new options; this object is not changed
     */
    public TxOptions readOnly() {
        return new TxOptions(isolationLevel, true);
    }

    /**
     * Returns the isolation level.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TxQueryBuilderStateTest.java">TxQueryBuilderStateTest</a>):
     * {@snippet class="org.lambdaql.query.TxQueryBuilderStateTest" region="tx-options"}
     *
     * @return the level, or {@code null} for the default of the database or the transaction manager
     */
    public Isolation isolationLevel() {
        return isolationLevel;
    }

    /**
     * Tells if the transaction is read-only.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TxQueryBuilderStateTest.java">TxQueryBuilderStateTest</a>):
     * {@snippet class="org.lambdaql.query.TxQueryBuilderStateTest" region="tx-options"}
     *
     * @return {@code true} after {@link #readOnly()}
     */
    public boolean isReadOnly() {
        return readOnly;
    }

    /**
     * Describes the options, for logs and test messages.
     *
     * @return for example {@code TxOptions[isolation=SERIALIZABLE, readOnly=true]}
     */
    @Override
    public String toString() {
        return "TxOptions[isolation=" + (isolationLevel == null ? "default" : isolationLevel) + ", readOnly=" + readOnly + "]";
    }
}
