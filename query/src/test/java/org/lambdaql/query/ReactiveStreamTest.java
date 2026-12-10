package org.lambdaql.query;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import javax.sql.DataSource;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lambdaql.query.By.asc;

/**
 * A local mode handle in a Reactor {@code Flux} (ROADMAP D88 9.3): {@code Flux.using} opens the handle when the
 * subscriber comes and closes it on completion, on cancel and on error. A closed handle refuses new queries with
 * {@code LQL-4057}, which is how the tests see that it was closed.
 */
@SpringBootTest(classes = ReactiveStreamTest.Context.class)
@ActiveProfiles("test")
class ReactiveStreamTest {

    @Autowired
    private EntityManagerFactory emf;

    @Autowired
    private DataSource dataSource;

    private QueryBuilder qb;

    /** The handle that the flux opened (the test checks it after the flux ended). */
    private final AtomicReference<TxQueryBuilder> opened = new AtomicReference<>();

    @BeforeEach
    void seed() {
        qb = new QueryBuilder(emf);
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            for (String e : List.of("Item", "Order", "Customer", "Archive", "VOrder", "IdOrder")) {
                em.createQuery("delete from " + e).executeUpdate();
            }
            for (int i = 1; i <= 6; i++) {
                Order o = new Order();
                o.setPrice(i * 10);
                o.setActive(i % 2 == 1);
                em.persist(o);
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    @Test
    void fluxUsingClosesHandle() throws Exception {
        // @start region="tx-flux"
        // the handle is opened per subscriber and closed when the flux completes, is cancelled or fails
        Flux<Double> prices = Flux.using(() -> qb.begin(TxOptions.of().readOnly()),
                        tx -> Flux.fromStream(tx.from(Order.class).orderBy(o -> asc(o.getPrice()))
                                .select(o -> o.getPrice()).fetchSize(500).toStream()),
                        TxQueryBuilder::close)
                .subscribeOn(Schedulers.boundedElastic());      // the handle may move between threads (local mode)
        // @end
        assertEquals(List.of(10.0, 20.0, 30.0, 40.0, 50.0, 60.0), prices.collectList().block());
        // the handle holds a connection until it is closed
        assertEquals(0, dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean().getActiveConnections());
    }

    @Test
    void takeCancelsAndClosesHandle() {
        // take(1) cancels the source after the first element
        assertEquals(List.of(10.0), prices().take(1).collectList().block());
        assertClosed();
    }

    @Test
    void errorClosesHandle() {
        Flux<Double> failing = prices().map(p -> {
            if (p > 20) throw new IllegalStateException("fail at " + p);
            return p;
        });
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> failing.collectList().block());
        assertEquals("fail at 30.0", e.getMessage());
        assertClosed();
    }

    @Test
    void errorInResourceFunctionClosesHandle() {
        // the resource function fails after the handle was opened: the handle is still closed
        Flux<Double> failing = Flux.using(
                () -> qb.begin(),
                tx -> {
                    opened.set(tx);
                    throw new IllegalStateException("fail in the resource function");
                },
                TxQueryBuilder::close);
        assertThrows(IllegalStateException.class, () -> failing.collectList().block());
        assertClosed();
    }

    @Test
    void closedWithoutCommitRollsBack() {
        // a flux that changes rows and does not commit: close rolls the change back
        Flux<Integer> change = Flux.using(
                () -> qb.begin(),
                tx -> {
                    opened.set(tx);
                    return Flux.just(tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getPrice() == 10).execute());
                },
                TxQueryBuilder::close);
        assertEquals(List.of(1), change.collectList().block());
        assertClosed();
        assertEquals(0, qb.from(Order.class).where(o -> o.getPrice() == 99).count());
    }

    /** A flux of the prices in a handle of its own; the handle is kept in {@link #opened}. */
    private Flux<Double> prices() {
        return Flux.using(
                        () -> qb.begin(),
                        tx -> {
                            opened.set(tx);
                            return Flux.fromStream(tx.from(Order.class).orderBy(o -> asc(o.getPrice()))
                                    .select(o -> o.getPrice()).toStream());
                        },
                        TxQueryBuilder::close)
                .subscribeOn(Schedulers.boundedElastic());
    }

    private void assertClosed() {
        TxQueryBuilder tx = opened.get();
        assertNotNull(tx, "the flux opened a handle");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> tx.from(Order.class).count());
        assertTrue(e.getMessage().contains("LQL-4057"), e.getMessage());
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
