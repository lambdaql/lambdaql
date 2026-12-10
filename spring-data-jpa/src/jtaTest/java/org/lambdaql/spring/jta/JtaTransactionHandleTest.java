package org.lambdaql.spring.jta;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceContext;
import org.hibernate.Session;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lambdaql.query.Isolation;
import org.lambdaql.query.QueryBuilder;
import org.lambdaql.query.TxOptions;
import org.lambdaql.query.TxQueryBuilder;
import org.lambdaql.spring.SpringQueryBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.InvalidIsolationLevelException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.jta.JtaTransactionManager;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The transaction handle {@code QueryBuilder.begin()} under JTA (Spring Boot 4, Atomikos, MariaDB XA; ROADMAP D88).
 * The auto-configured {@code QueryBuilder} is the Spring mode: the handle is a REQUIRES_NEW transaction of the
 * {@code JtaTransactionManager}. lambdaQL never sets an isolation level on the connection under JTA; it only passes
 * the level to the transaction definition, so the result depends on the transaction manager. The test needs the local
 * MariaDB: {@code ./gradlew :spring-data-jpa:testJta -Dlql.db=mariadb}.
 */
@SpringBootTest(classes = JtaTestApplication.class)
@ActiveProfiles("jta")
class JtaTransactionHandleTest {

    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private QueryBuilder qb;
    @Autowired
    private EntityManagerFactory emf;
    @PersistenceContext
    private EntityManager shared;

    private TransactionTemplate tx;

    @BeforeEach
    void seed() {
        tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            shared.createQuery("delete from JtaPart").executeUpdate();
            shared.createQuery("delete from JtaBox").executeUpdate();
            JtaBox box = new JtaBox(1L, "box1");
            shared.persist(box);
            shared.persist(new JtaPart(10L, 1, box));
            shared.persist(new JtaPart(11L, 1, box));
            shared.persist(new JtaPart(12L, 1, box));
        });
    }

    @Test
    void springModeHandleUnderJta() {
        assertInstanceOf(JtaTransactionManager.class, transactionManager);
        assertInstanceOf(SpringQueryBuilder.class, qb);
        assertNoTransaction();

        try (TxQueryBuilder h = qb.begin()) {
            // a JTA transaction is active on this thread
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals(1, h.update(JtaPart.class).set(p -> p.setQty(5)).where(p -> p.getId() == 10L).execute());
            h.commit();
        }
        assertNoTransaction();
        assertEquals(5, qty(10L));

        // close() without commit() rolls back
        try (TxQueryBuilder h = qb.begin()) {
            h.update(JtaPart.class).set(p -> p.setQty(6)).where(p -> p.getId() == 11L).execute();
        }
        assertNoTransaction();
        assertEquals(1, qty(11L));

        // an explicit rollback
        TxQueryBuilder h = qb.begin();
        h.update(JtaPart.class).set(p -> p.setQty(7)).where(p -> p.getId() == 12L).execute();
        h.rollback();
        assertNoTransaction();
        assertEquals(1, qty(12L));
    }

    @Test
    void requiresNewUnderJta() {
        tx.executeWithoutResult(outer -> {
            // the outer JTA transaction changes a row of its own
            qb.update(JtaPart.class).set(p -> p.setQty(9)).where(p -> p.getId() == 10L).execute();
            // the handle suspends it, and its commit stays when the outer transaction rolls back
            try (TxQueryBuilder h = qb.begin()) {
                assertEquals(1, h.update(JtaPart.class).set(p -> p.setQty(8)).where(p -> p.getId() == 11L).execute());
                h.commit();
            }
            // the outer transaction is current again
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            outer.setRollbackOnly();
        });
        assertNoTransaction();
        assertEquals(8, qty(11L));
        assertEquals(1, qty(10L));
    }

    @Test
    void isolationRejectedByJtaManager() {
        // the default JtaTransactionManager does not support an isolation level in the definition; the exception
        // of Spring comes through as it is, and no transaction is left
        assertThrows(InvalidIsolationLevelException.class,
                () -> qb.begin(TxOptions.of().isolation(Isolation.READ_COMMITTED)));
        assertNoTransaction();
        assertThrows(InvalidIsolationLevelException.class, () -> qb.runTransaction(
                TxOptions.of().isolation(Isolation.SERIALIZABLE), h -> h.from(JtaPart.class).count()));
        assertNoTransaction();
    }

    @Test
    void isolationIgnoredWhenOnlyAllowed() throws SQLException {
        JtaTransactionManager jta = (JtaTransactionManager) transactionManager;
        jta.setAllowCustomIsolationLevels(true);
        try {
            // MariaDB defaults to REPEATABLE READ; the READ_COMMITTED of the handle is not applied to the connection
            try (TxQueryBuilder h = qb.begin(TxOptions.of().isolation(Isolation.READ_COMMITTED))) {
                assertEquals(3, h.from(JtaPart.class).count());          // the first read fixes the snapshot
                int level = h.entityManager().unwrap(Session.class)
                        .doReturningWork(Connection::getTransactionIsolation);
                assertEquals(Connection.TRANSACTION_REPEATABLE_READ, level, "connection isolation level");
                insertPartInOtherConnection(13L);
                // READ_COMMITTED would see the committed row; the snapshot of REPEATABLE READ does not
                assertEquals(3, h.from(JtaPart.class).count());
                h.commit();
            }
            assertNoTransaction();
        } finally {
            jta.setAllowCustomIsolationLevels(false);
        }
        assertEquals(4, qb.from(JtaPart.class).count());
    }

    @Test
    void readOnlyRejectsDmlUnderJta() {
        try (TxQueryBuilder h = qb.begin(TxOptions.of().readOnly())) {
            assertEquals(3, h.from(JtaPart.class).count());
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> h.update(JtaPart.class).set(p -> p.setQty(9)).where(p -> p.getId() == 10L).execute());
            assertTrue(e.getMessage().contains("LQL-4058"), e.getMessage());
            h.commit();
        }
        assertNoTransaction();
        assertEquals(1, qty(10L));
    }

    @Test
    void localModeOnJtaUnitFails() {
        // a QueryBuilder made from the factory is the local mode, which cannot begin a transaction on a JTA unit
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new QueryBuilder(emf).begin());
        assertTrue(e.getMessage().contains("LQL-4059"), e.getMessage());
        assertNoTransaction();
    }

    private int qty(long id) {
        return qb.from(JtaPart.class).where(p -> p.getId() == id).toList().get(0).getQty();
    }

    private static void assertNoTransaction() {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertFalse(TransactionSynchronizationManager.isSynchronizationActive());
        assertTrue(TransactionSynchronizationManager.getResourceMap().isEmpty(),
                "resources left on the thread: " + TransactionSynchronizationManager.getResourceMap().keySet());
    }

    /** Inserts and commits a part through a plain JDBC connection, outside every JTA transaction. */
    private static void insertPartInOtherConnection(long id) throws SQLException {
        String url = env("LQL_MARIADB_URL", "jdbc:mariadb://localhost:3306/lql_verify");
        try (Connection c = DriverManager.getConnection(url, env("LQL_MARIADB_USER", "root"), env("LQL_DB_PASSWORD", ""));
             Statement s = c.createStatement()) {
            c.setAutoCommit(true);
            s.executeUpdate("insert into SQ_JTA_PART (id, qty, box_id) values (" + id + ", 1, 1)");
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isEmpty() ? fallback : value;
    }
}
