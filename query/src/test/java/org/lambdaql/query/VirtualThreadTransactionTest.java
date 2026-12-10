package org.lambdaql.query;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Local mode handles on virtual threads (ROADMAP D88 9.1): more virtual threads than pool connections, each with its
 * own handle. A handle holds one connection until it ends, so the threads that find the pool empty wait for it and
 * every one of them finishes.
 */
@SpringBootTest(classes = VirtualThreadTransactionTest.Context.class)
@ActiveProfiles("test")
// a pool-exhaustion bug would hang the threads that wait for a connection: fail instead
@Timeout(60)
class VirtualThreadTransactionTest {

    private static final int THREADS = 100;

    @Autowired
    private EntityManagerFactory emf;

    @Autowired
    private DataSource dataSource;

    private QueryBuilder qb;

    @BeforeEach
    void seed() {
        qb = new QueryBuilder(emf);
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            for (String e : List.of("Item", "Order", "Customer", "Archive", "VOrder", "IdOrder")) {
                em.createQuery("delete from " + e).executeUpdate();
            }
            // one counter row per virtual thread: the status is its number, the price is its counter
            for (int i = 1; i <= THREADS; i++) {
                Order o = new Order();
                o.setStatus((short) i);
                o.setPrice(0);
                em.persist(o);
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    @Test
    void manyVirtualThreadsWithOwnHandles() throws Exception {
        int poolSize = dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize();
        assertTrue(THREADS > poolSize, "more threads than connections: " + THREADS + " > " + poolSize);
        // @start region="tx-virtual-threads"
        // one handle per virtual thread: every handle holds one connection, so threads beyond the pool size wait
        List<Callable<Void>> work = new ArrayList<>();
        for (int i = 1; i <= THREADS; i++) {
            short number = (short) i;
            work.add(() -> {
                try (TxQueryBuilder tx = qb.begin()) {
                    tx.update(Order.class).set(o -> o.setPrice(o.getPrice() + number))
                            .where(o -> o.getStatus() == number).execute();
                    tx.commit();
                }
                return null;
            });
        }
        List<Future<Void>> done;
        try (ExecutorService virtual = Executors.newVirtualThreadPerTaskExecutor()) {
            done = virtual.invokeAll(work);     // waits for every task
        }
        // @end
        for (Future<Void> f : done) f.get();    // a task that failed throws here
        // every task committed its own row (a failed task would leave 0), so the sum is exact
        long sum = 0;
        List<Order> rows = qb.from(Order.class).toList();
        assertEquals(THREADS, rows.size());
        for (Order o : rows) {
            assertEquals(o.getStatus(), (int) o.getPrice());
            sum += (long) o.getPrice();
        }
        assertEquals((long) THREADS * (THREADS + 1) / 2, sum);
        // every handle gave its connection back
        assertEquals(0, dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean().getActiveConnections());
    }

    @Test
    void manyVirtualThreadsUpdateTheSameRow() throws Exception {
        // all handles change one row: the database serializes them, and no increment is lost
        List<Future<?>> results = new ArrayList<>();
        try (ExecutorService virtual = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 1; i <= THREADS; i++) {
                results.add(virtual.submit(() -> {
                    try (TxQueryBuilder tx = qb.begin()) {
                        tx.update(Order.class).set(o -> o.setPrice(o.getPrice() + 1)).where(o -> o.getStatus() == 1).execute();
                        tx.commit();
                    }
                }));
            }
        }
        for (Future<?> f : results) f.get();
        assertEquals(0, dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean().getActiveConnections());
        double price = qb.from(Order.class).where(o -> o.getStatus() == 1).select(o -> o.getPrice()).toList().get(0);
        assertEquals((double) THREADS, price);
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
