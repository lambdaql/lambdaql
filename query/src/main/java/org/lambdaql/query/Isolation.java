package org.lambdaql.query;

import java.sql.Connection;

/**
 * The isolation level of a transaction opened by lambdaQL (ROADMAP D88). Give it with
 * {@link TxOptions#isolation(Isolation)}. When the options have no level, the default of the database (or of the
 * transaction manager) is used.
 * <p>
 * If the database or the transaction manager does not support the level, its own error is passed on as is.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TxQueryBuilderStateTest.java">TxQueryBuilderStateTest</a>):
 * {@snippet class="org.lambdaql.query.TxQueryBuilderStateTest" region="tx-options"}
 */
public enum Isolation {
    /** Reads rows that other transactions changed but did not commit yet. */
    READ_UNCOMMITTED(Connection.TRANSACTION_READ_UNCOMMITTED),
    /** Reads only committed rows. */
    READ_COMMITTED(Connection.TRANSACTION_READ_COMMITTED),
    /** Reading the same row again in the transaction gives the same values. */
    REPEATABLE_READ(Connection.TRANSACTION_REPEATABLE_READ),
    /** Transactions behave as if they ran one after another. */
    SERIALIZABLE(Connection.TRANSACTION_SERIALIZABLE);

    private final int jdbcLevel;

    Isolation(int jdbcLevel) {
        this.jdbcLevel = jdbcLevel;
    }

    /**
     * Returns the JDBC value of this level: a {@code java.sql.Connection.TRANSACTION_*} constant. Spring's
     * {@code TransactionDefinition.ISOLATION_*} constants have the same values.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TxQueryBuilderStateTest.java">TxQueryBuilderStateTest</a>):
     * {@snippet class="org.lambdaql.query.TxQueryBuilderStateTest" region="isolation"}
     *
     * @return the value for {@link Connection#setTransactionIsolation(int)}
     */
    public int jdbcLevel() {
        return jdbcLevel;
    }
}
