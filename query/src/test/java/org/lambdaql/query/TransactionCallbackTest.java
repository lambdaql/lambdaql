package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The callbacks {@code QueryBuilder.transaction(...)} and {@code runTransaction(...)} (ROADMAP D88 5.2): they open a
 * handle, run the work, commit when the handle is still in progress, roll back and rethrow the same exception when
 * the work fails, and always close the handle.
 */
@SpringBootTest(classes = TransactionCallbackTest.Context.class)
@ActiveProfiles("test")
class TransactionCallbackTest {

    @Autowired
    private EntityManagerFactory emf;

    private QueryBuilder qb;

    /** A builder whose handles run on a {@link RecordingTxControl} made by the test, to see the calls and fail them. */
    private static final class RecordingQueryBuilder extends ControlledQueryBuilder {

        private final RecordingTxControl control;

        RecordingQueryBuilder(EntityManagerFactory emf, RecordingTxControl control) {
            super(emf);
            this.control = control;
        }

        @Override
        public TxQueryBuilder begin(TxOptions options) {
            return open(control.entityManager(), control, options);
        }
    }

    @BeforeEach
    void seed() {
        qb = new QueryBuilder(emf);
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            for (String e : List.of("Item", "Order", "Customer", "Archive", "VOrder", "IdOrder")) {
                em.createQuery("delete from " + e).executeUpdate();
            }
            for (int i = 1; i <= 3; i++) {
                Order o = new Order();
                o.setPrice(i * 10);
                o.setStatus((short) i);
                o.setActive(true);
                em.persist(o);
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    private long changed() {
        return qb.from(Order.class).where(o -> o.getPrice() == 99).count();
    }

    @Test
    void transactionReturnsAndCommits() {
        // @start region="tx-callback"
        int n = qb.transaction(tx ->
                tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() <= 2).execute());
        // @end
        assertEquals(2, n);
        assertEquals(2, changed());
    }

    @Test
    void runTransactionCommits() {
        // @start region="tx-run"
        qb.runTransaction(tx -> tx.delete(Order.class).where(o -> o.getStatus() == 3).execute());
        // @end
        assertEquals(2, qb.from(Order.class).count());
    }

    @Test
    void optionsAreUsed() {
        // @start region="tx-isolation"
        int n = qb.transaction(TxOptions.of().isolation(Isolation.READ_COMMITTED),
                tx -> tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute());
        // @end
        assertEquals(1, n);
        qb.runTransaction(TxOptions.of().readOnly(), tx -> assertEquals(3, tx.from(Order.class).count()));
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> qb.runTransaction(
                TxOptions.of().readOnly(), tx -> tx.delete(Order.class).where(o -> o.getStatus() > 0).execute()));
        assertTrue(e.getMessage().contains("LQL-4058"), e.getMessage());
        assertEquals(3, qb.from(Order.class).count());
    }

    @Test
    void checkedExceptionRollsBackAndPropagates() {
        IOException failure = new IOException("x");
        IOException caught = null;
        // @start region="tx-checked"
        try {
            qb.runTransaction(tx -> {
                tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
                throw failure;
            });
        } catch (IOException e) {
            // the work failed: the update was rolled back, and the same exception comes out
            caught = e;
        }
        // @end
        assertSame(failure, caught);
        assertEquals(0, changed());
    }

    @Test
    void checkedExceptionOfResultWorkPropagates() {
        IOException failure = new IOException("y");
        IOException thrown = assertThrows(IOException.class, () -> qb.transaction(tx -> {
            tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
            if (tx != null) throw failure;
            return 1;
        }));
        assertSame(failure, thrown);
        assertEquals(0, changed());
    }

    @Test
    void runtimeExceptionRollsBack() {
        IllegalArgumentException failure = new IllegalArgumentException("bad");
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, () -> qb.transaction(tx -> {
            tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
            throw failure;
        }));
        assertSame(failure, thrown);
        assertEquals(0, changed());
    }

    @Test
    void rollbackInsideSkipsCommit() {
        // @start region="tx-rollback-inside"
        int n = qb.transaction(tx -> {
            int updated = tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
            tx.rollback();                  // the work decides: no commit, no exception
            return updated;
        });
        // @end
        assertEquals(1, n);
        assertEquals(0, changed());
    }

    @Test
    void commitInsideIsNotRepeated() {
        RecordingTxControl control = new RecordingTxControl(emf.createEntityManager());
        new RecordingQueryBuilder(emf, control).runTransaction(tx -> {
            tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
            tx.commit();
        });
        assertEquals(List.of("commit", "release"), control.ends());
        assertEquals(1, changed());
    }

    @Test
    void handleIsClosedAfterNormalReturn() {
        RecordingTxControl control = new RecordingTxControl(emf.createEntityManager());
        new RecordingQueryBuilder(emf, control).runTransaction(tx -> tx.from(Order.class).count());
        assertEquals(List.of("commit", "release"), control.ends());
    }

    @Test
    void failedCommitThrowsAndReleases() {
        RecordingTxControl control = new RecordingTxControl(emf.createEntityManager());
        RuntimeException failure = new RuntimeException("commit failed");
        control.commitFailure = failure;
        RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> new RecordingQueryBuilder(emf, control).runTransaction(tx -> tx.from(Order.class).count()));
        assertSame(failure, thrown);
        assertEquals(List.of("commit", "release"), control.ends());
    }

    @Test
    void rollbackFailureIsSuppressed() {
        RecordingTxControl control = new RecordingTxControl(emf.createEntityManager());
        RuntimeException rollbackFailure = new RuntimeException("rollback failed");
        control.rollbackFailure = rollbackFailure;
        IllegalStateException original = new IllegalStateException("work failed");
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> new RecordingQueryBuilder(emf, control).transaction(tx -> {
                    throw original;
                }));
        assertSame(original, thrown);
        assertEquals(List.of(rollbackFailure), List.of(thrown.getSuppressed()));
        assertEquals(List.of("rollback", "release"), control.ends());
    }

    @Test
    void noCheckedExceptionNeedsNoTryCatch() {
        // no throws clause and no try: E is found as RuntimeException from the lambda body
        long count = qb.transaction(tx -> tx.from(Order.class).count());
        qb.runTransaction(tx -> tx.from(Order.class).count());
        assertEquals(3, count);
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
