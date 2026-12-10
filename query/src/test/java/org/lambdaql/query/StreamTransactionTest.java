package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TransactionRequiredException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lambdaql.query.By.asc;

/**
 * {@code toStream()} with a Spring shared entity manager: a cursor needs a bound entity manager (ROADMAP D88).
 * Without a transaction (or open-in-view) it fails with {@code LQL-4056} before any row is read.
 * Paths that open no cursor ({@code before}, {@code limit(0)}) and the factory-based builder keep working.
 */
@SpringBootTest(classes = StreamTransactionTest.Context.class)
@ActiveProfiles("test")
class StreamTransactionTest {

    @Autowired
    private EntityManagerFactory emf;

    @Autowired
    private PlatformTransactionManager txManager;

    private EntityManager shared;
    private QueryBuilder qb;

    record OrderView(Long id, double price) {
    }

    @BeforeEach
    void seed() {
        shared = SharedEntityManagerCreator.createSharedEntityManager(emf);
        qb = new QueryBuilder(shared);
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

    private static void assertNeedsTransaction(TransactionRequiredException e) {
        assertTrue(e.getMessage().contains("LQL-4056"), e.getMessage());
    }

    @Test
    void cursorStreamOutsideTransactionFails() {
        // @start region="stream-needs-transaction"
        // a shared entity manager (Spring) without a transaction: the cursor is not opened, no row is read
        TransactionRequiredException e = assertThrows(TransactionRequiredException.class,
                () -> qb.from(Order.class).orderBy(o -> asc(o.getPrice())).toStream());
        // @end
        assertNeedsTransaction(e);
        assertNeedsTransaction(assertThrows(TransactionRequiredException.class,
                () -> qb.from(Order.class).where(o -> o.isActive()).toStream()));
        assertNeedsTransaction(assertThrows(TransactionRequiredException.class,
                () -> qb.from(Order.class).orderBy(o -> asc(o.getPrice())).limit(3).toStream()));
        assertNeedsTransaction(assertThrows(TransactionRequiredException.class,
                () -> qb.from(Order.class).select(o -> o.getPrice()).toStream()));
        assertNeedsTransaction(assertThrows(TransactionRequiredException.class,
                () -> qb.from(Order.class).orderBy(o -> asc(o.getPrice())).select(o -> o.getPrice()).toStream()));
    }

    @Test
    void cursorStreamInsideTransactionWorks() {
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            try (Stream<Order> rows = qb.from(Order.class).toStream()) {
                assertEquals(6, rows.count());
            }
            try (Stream<Order> rows = qb.from(Order.class).orderBy(o -> asc(o.getPrice())).toStream()) {
                assertEquals(6, rows.count());
            }
            try (Stream<Double> rows = qb.from(Order.class).select(o -> o.getPrice()).toStream()) {
                assertEquals(6, rows.count());
            }
        });
    }

    @Test
    void cursorStreamWithOpenInViewWorks() {
        EntityManager em = emf.createEntityManager();
        TransactionSynchronizationManager.bindResource(emf, new EntityManagerHolder(em));
        try {
            try (Stream<Order> rows = qb.from(Order.class).toStream()) {
                assertEquals(6, rows.count());
            }
        } finally {
            TransactionSynchronizationManager.unbindResource(emf);
            em.close();
        }
    }

    @Test
    void cursorlessStreamsStillWorkOutsideTransaction() {
        List<Order> whole = qb.from(Order.class).orderBy(o -> asc(o.getPrice())).limit(100).toList();
        // before(...) reads the rows into a list first, so it opens no cursor
        try (Stream<Order> rows = qb.from(Order.class).orderBy(o -> asc(o.getPrice())).before(whole.get(4)).limit(2).toStream()) {
            assertEquals(whole.subList(2, 4).stream().map(Order::getId).toList(), rows.map(Order::getId).toList());
        }
        // limit(0) is an empty stream
        try (Stream<Order> rows = qb.from(Order.class).orderBy(o -> asc(o.getPrice())).limit(0).toStream()) {
            assertEquals(0, rows.count());
        }
        try (Stream<Order> rows = qb.from(Order.class).limit(0).toStream()) {
            assertEquals(0, rows.count());
        }
    }

    @Test
    void factoryBuilderStreamUnchanged() {
        try (Stream<Order> rows = new QueryBuilder(emf).from(Order.class).toStream()) {
            assertEquals(6, rows.count());
        }
    }

    @Test
    void exportSelectedValues() {
        List<String> lines = new ArrayList<>();
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            // @start region="stream-export"
            // a large export inside a transaction: values (not entities) are read in parts and not kept in memory
            try (Stream<OrderView> rows = qb.from(Order.class)
                    .orderBy(o -> asc(o.getPrice()))
                    .select(o -> new OrderView(o.getId(), o.getPrice()))
                    .fetchSize(500)
                    .toStream()) {
                rows.forEach(r -> lines.add(r.id() + "," + r.price()));
            }
            // @end
        });
        assertEquals(6, lines.size());
        assertTrue(lines.getFirst().endsWith(",10.0"), lines.getFirst());
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
