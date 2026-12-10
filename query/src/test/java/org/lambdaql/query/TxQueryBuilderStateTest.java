package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Connection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The states of a transaction handle (ROADMAP D88 5.2): in progress, ended (committed or rolled back), closed.
 * Handles are opened through {@link QueryBuilder#newTransaction} with a {@link RecordingTxControl}, so the test sees
 * which ending and clean-up calls the handle makes and in which order. It also checks the read-only DML check.
 */
@SpringBootTest(classes = TxQueryBuilderStateTest.Context.class)
@ActiveProfiles("test")
class TxQueryBuilderStateTest {

    @Autowired
    private EntityManagerFactory emf;

    private ControlledQueryBuilder qb;

    /** A row type for the derived-table and CTE entry methods. */
    record Row(Long id, double price) {
    }

    @BeforeEach
    void seed() {
        qb = new ControlledQueryBuilder(emf);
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

    private TxQueryBuilder open(RecordingTxControl control, TxOptions options) {
        return qb.open(control.entityManager(), control, options);
    }

    private static void assertCode(String code, Throwable e) {
        assertTrue(e.getMessage().contains(code), e.getMessage());
    }

    @Test
    void commitThenQueryFails() {
        RecordingTxControl control = new RecordingTxControl(emf.createEntityManager());
        // @start region="ended"
        try (TxQueryBuilder tx = open(control, TxOptions.of())) {
            tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
            tx.commit();
            // the handle has ended: start a new one for more work
            IllegalStateException e = assertThrows(IllegalStateException.class, () -> tx.from(Order.class));
            assertCode("LQL-4057", e);
        }
        // @end
        assertEquals(List.of("commit", "release"), control.ends());
        assertEquals(1, qb.from(Order.class).where(o -> o.getPrice() == 99).count());
    }

    @Test
    void closeWithoutCommitRollsBack() {
        RecordingTxControl control = new RecordingTxControl(emf.createEntityManager());
        try (TxQueryBuilder tx = open(control, TxOptions.of())) {
            assertSame(control.entityManager(), tx.entityManager());
            assertEquals(1, tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute());
            assertEquals(1, tx.from(Order.class).where(o -> o.getPrice() == 99).count());
        }
        assertEquals(List.of("rollback", "release"), control.ends());
        assertEquals(0, qb.from(Order.class).where(o -> o.getPrice() == 99).count());
    }

    @Test
    void closeTwiceIsNoOp() {
        RecordingTxControl control = new RecordingTxControl(emf.createEntityManager());
        TxQueryBuilder tx = open(control, TxOptions.of());
        tx.close();
        List<String> afterFirst = control.calls();
        tx.close();
        assertEquals(afterFirst, control.calls());
        assertEquals(List.of("rollback", "release"), control.ends());
        assertCode("LQL-4057", assertThrows(IllegalStateException.class, tx::commit));
        assertCode("LQL-4057", assertThrows(IllegalStateException.class, tx::rollback));
        assertCode("LQL-4057", assertThrows(IllegalStateException.class, () -> tx.from(Order.class)));
        assertCode("LQL-4057", assertThrows(IllegalStateException.class, tx::entityManager));
    }

    @Test
    void commitAfterRollbackFails() {
        RecordingTxControl control = new RecordingTxControl(emf.createEntityManager());
        try (TxQueryBuilder tx = open(control, TxOptions.of())) {
            tx.rollback();
            assertCode("LQL-4057", assertThrows(IllegalStateException.class, tx::commit));
            assertCode("LQL-4057", assertThrows(IllegalStateException.class, tx::rollback));
            assertCode("LQL-4057", assertThrows(IllegalStateException.class, tx::entityManager));
        }
        assertEquals(List.of("rollback", "release"), control.ends());
    }

    @Test
    void failedCommitEndsHandle() {
        RecordingTxControl control = new RecordingTxControl(emf.createEntityManager());
        RuntimeException failure = new RuntimeException("commit failed");
        control.commitFailure = failure;
        TxQueryBuilder tx = open(control, TxOptions.of());
        assertSame(failure, assertThrows(RuntimeException.class, tx::commit));
        // the handle has ended: no second ending, close only cleans up
        assertCode("LQL-4057", assertThrows(IllegalStateException.class, tx::rollback));
        tx.close();
        assertEquals(List.of("commit", "release"), control.ends());
    }

    @Test
    void failedRollbackOnCloseStillReleases() {
        RecordingTxControl control = new RecordingTxControl(emf.createEntityManager());
        RuntimeException failure = new RuntimeException("rollback failed");
        control.rollbackFailure = failure;
        TxQueryBuilder tx = open(control, TxOptions.of());
        assertSame(failure, assertThrows(RuntimeException.class, tx::close));
        assertEquals(List.of("rollback", "release"), control.ends());
        tx.close();
        assertEquals(List.of("rollback", "release"), control.ends());
    }

    /** Queries built on a handle, to run after it ended. */
    private record Built(ExecutableUpdate<Order> update, SelectQuery<Order> select, ProcedureCall<Double> half) {
        static Built on(TxQueryBuilder tx) {
            return new Built(tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1),
                    tx.from(Order.class).where(o -> o.getStatus() == 1),
                    tx.call(() -> ProcedureTest.MathFns.half(1.0)));
        }
    }

    @Test
    void builtQueriesFailAfterEnd() {
        RecordingTxControl control = new RecordingTxControl(emf.createEntityManager());
        // @start region="built-after-end"
        ExecutableUpdate<Order> update;
        try (TxQueryBuilder tx = open(control, TxOptions.of())) {
            update = tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1);
            tx.commit();
        }
        // built while the handle was open, but it cannot run after the handle ended
        assertCode("LQL-4057", assertThrows(IllegalStateException.class, update::execute));
        // @end

        for (String ending : List.of("commit", "rollback", "close")) {
            control = new RecordingTxControl(emf.createEntityManager());
            TxQueryBuilder tx = open(control, TxOptions.of());
            Built built = Built.on(tx);
            switch (ending) {
                case "commit" -> tx.commit();
                case "rollback" -> tx.rollback();
                default -> tx.close();
            }
            assertRunsFail(built);
            tx.close();
            assertRunsFail(built);
        }
        // an ordinary builder is not affected
        assertEquals(1, qb.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute());
        assertEquals(1, qb.from(Order.class).where(o -> o.getPrice() == 99).count());
    }

    /** Every way to run the queries fails with LQL-4057, and no SQL is sent. */
    private static void assertRunsFail(Built built) {
        ExecutableUpdate<Order> update = built.update();
        SelectQuery<Order> select = built.select();
        List<Executable> runs = List.of(update::execute, update::executeOne, select::toList, select::count,
                select::exists, select::one, () -> select.toStream().close(),
                () -> select.select(o -> o.getPrice()).toList(), () -> select.orderBy(Order::getId).limit(1).toList(),
                built.half()::execute);
        for (Executable run : runs) {
            SqlCapture.start();
            IllegalStateException e = assertThrows(IllegalStateException.class, run);
            assertEquals(List.of(), SqlCapture.stop());
            assertCode("LQL-4057", e);
        }
    }

    @Test
    void controlEndedByItself() {
        RecordingTxControl control = new RecordingTxControl(emf.createEntityManager());
        TxQueryBuilder tx = open(control, TxOptions.of());
        Built built = Built.on(tx);
        control.endByItself();
        assertCode("LQL-4057", assertThrows(IllegalStateException.class, () -> tx.from(Order.class)));
        assertCode("LQL-4057", assertThrows(IllegalStateException.class, tx::commit));
        assertCode("LQL-4057", assertThrows(IllegalStateException.class, tx::rollback));
        assertCode("LQL-4057", assertThrows(IllegalStateException.class, tx::entityManager));
        assertRunsFail(built);
        // close does not roll back again; it only cleans up
        tx.close();
        tx.close();
        assertEquals(List.of("rollback", "release"), control.ends());
    }

    @Test
    void everyEntryChecksThread() {
        ValueQuery<Row> rows = qb.from(Order.class).select(o -> new Row(o.getId(), o.getPrice()));
        Cte<Row> cte = qb.with(rows);
        RecordingTxControl control = new RecordingTxControl(emf.createEntityManager());
        TxQueryBuilder tx = open(control, TxOptions.of());
        List<Executable> entries = List.of(
                () -> tx.from(Order.class),
                () -> tx.update(Order.class),
                () -> tx.delete(Order.class),
                () -> tx.insert(Archive.class),
                () -> tx.upsert(Archive.class),
                () -> tx.call(ProcedureTest.OrderProcs.class, p -> p.calc(1, 1.0)),
                () -> tx.exec(ProcedureTest.OrderProcs.class, p -> p.purge(9)),
                () -> tx.call(() -> ProcedureTest.MathFns.half(1.0)),
                () -> tx.from(rows),
                () -> tx.with(rows),
                () -> tx.from(cte),
                tx::entityManager,
                tx::commit,
                tx::rollback,
                tx::close);
        control.wrongThread = true;
        for (Executable entry : entries) {
            assertCode("LQL-4060", assertThrows(IllegalStateException.class, entry));
        }
        // checkThread came first: nothing else ran, and the handle is still in progress
        assertEquals(entries.size(), control.calls().size());
        assertEquals(List.of(), control.ends());
        control.wrongThread = false;
        assertEquals(3, tx.from(Order.class).count());
        tx.close();
        assertEquals(List.of("rollback", "release"), control.ends());
    }

    @Test
    void readOnlyRejectsDml() {
        RecordingTxControl control = new RecordingTxControl(emf.createEntityManager());
        // @start region="read-only-dml"
        try (TxQueryBuilder tx = open(control, TxOptions.of().readOnly())) {
            // reading works
            assertEquals(3, tx.from(Order.class).count());
            // UPDATE, DELETE, INSERT and upsert fail before any SQL is sent
            ExecutableUpdate<Order> update = tx.update(Order.class).set(o -> o.setPrice(1)).where(o -> o.getStatus() == 1);
            ExecutableDelete<Order> delete = tx.delete(Order.class).where(o -> o.getStatus() == 2);
            ExecutableInsert<Archive> insert = tx.insert(Archive.class).values(a -> { a.setId(100L); a.setPrice(1.0); });
            ExecutableInsert<Archive> upsert = tx.upsert(Archive.class).values(a -> { a.setId(100L); a.setPrice(1.0); });
            ExecutableInsert<Archive> insertSelect = tx.insert(Archive.class).from(Order.class).where(o -> o.getStatus() == 1)
                    .select((a, o) -> { a.setId(o.getId()); a.setPrice(o.getPrice()); });
            for (Executable dml : List.<Executable>of(update::execute, update::executeOne, delete::execute,
                    delete::executeOne, insert::execute, upsert::execute, insertSelect::execute)) {
                SqlCapture.start();
                IllegalStateException e = assertThrows(IllegalStateException.class, dml);
                assertEquals(List.of(), SqlCapture.stop());
                assertCode("LQL-4058", e);
            }
            // a procedure call is not checked: lambdaQL cannot know what it changes
            assertNotNull(tx.call(ProcedureTest.OrderProcs.class, p -> p.calc(1, 1.0)));
            assertNotNull(tx.exec(ProcedureTest.OrderProcs.class, p -> p.purge(9)));
            assertNotNull(tx.call(() -> ProcedureTest.MathFns.half(1.0)));
        }
        // @end
        assertEquals(3, qb.from(Order.class).where(o -> o.getPrice() > 1).count());
        // a handle without readOnly() runs the same DML
        RecordingTxControl writable = new RecordingTxControl(emf.createEntityManager());
        try (TxQueryBuilder tx = open(writable, TxOptions.of())) {
            assertEquals(1, tx.update(Order.class).set(o -> o.setPrice(1)).where(o -> o.getStatus() == 1).execute());
        }
    }

    @Test
    void workTypesTakeHandle() throws java.io.IOException {
        RecordingTxControl control = new RecordingTxControl(emf.createEntityManager());
        try (TxQueryBuilder tx = open(control, TxOptions.of())) {
            // E is found from the lambda body: RuntimeException when nothing checked is thrown
            TxWork<Long, RuntimeException> count = t -> t.from(Order.class).count();
            TxAction<java.io.IOException> check = t -> {
                if (t.from(Order.class).count() == 0) throw new java.io.IOException("no orders");
            };
            assertEquals(3, count.run(tx));
            check.run(tx);
        }
        assertEquals(List.of("rollback", "release"), control.ends());
    }

    @Test
    void optionsAreImmutable() {
        // @start region="tx-options"
        TxOptions base = TxOptions.of();
        TxOptions options = base.isolation(Isolation.SERIALIZABLE).readOnly();
        assertEquals(Isolation.SERIALIZABLE, options.isolationLevel());
        assertTrue(options.isReadOnly());
        // each method returns a new object; the first one is unchanged
        assertNull(base.isolationLevel());
        assertTrue(!base.isReadOnly());
        // @end
        assertNotSame(base, options);
        assertEquals(Isolation.READ_COMMITTED, options.isolation(Isolation.READ_COMMITTED).isolationLevel());
        assertTrue(options.isolation(Isolation.READ_COMMITTED).isReadOnly());
    }

    @Test
    void isolationJdbcLevels() {
        // @start region="isolation"
        assertEquals(Connection.TRANSACTION_READ_UNCOMMITTED, Isolation.READ_UNCOMMITTED.jdbcLevel());
        assertEquals(Connection.TRANSACTION_READ_COMMITTED, Isolation.READ_COMMITTED.jdbcLevel());
        assertEquals(Connection.TRANSACTION_REPEATABLE_READ, Isolation.REPEATABLE_READ.jdbcLevel());
        assertEquals(Connection.TRANSACTION_SERIALIZABLE, Isolation.SERIALIZABLE.jdbcLevel());
        // @end
    }

    /** Minimal Spring context: H2 from application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
