package org.lambdaql.query;

import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceUnitUtil;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lambdaql.query.By.asc;

/**
 * {@code lazyOthers()} (ROADMAP D89): a query reads only the associations named by {@code fetch}; every other
 * association mapped EAGER stays lazy. {@link Crate} has an EAGER {@code @ManyToOne} customer and a list of tags;
 * {@link Locker} has an EAGER inverse {@code @OneToOne} badge, which Hibernate cannot make lazy, so it is joined.
 */
@SpringBootTest(classes = LazyOthersTest.Context.class)
@ActiveProfiles("test")
class LazyOthersTest {

    @Autowired
    private EntityManagerFactory emf;

    private QueryBuilder qb;

    private PersistenceUnitUtil util;

    /** A crate with its id, for the projection test. */
    record CrateRow(Long id, Crate crate) {
    }

    @BeforeEach
    void setUp() {
        qb = new QueryBuilder(emf);
        util = emf.getPersistenceUnitUtil();
        clean();
        inTransaction(em -> {
            for (int i = 1; i <= 3; i++) {
                Customer customer = new Customer(100 + i, "lc" + i, null);
                em.persist(customer);
                Crate crate = new Crate((long) i, "k" + i, customer);
                for (int t = 1; t <= i; t++) crate.getTags().add("t" + t);
                em.persist(crate);
                Locker locker = new Locker((long) i, "l" + i);
                em.persist(locker);
                em.persist(new Badge((long) i, "b" + i, locker));
            }
        });
    }

    @AfterEach
    void tearDown() {
        clean();   // other test classes delete every customer; a crate that points to one would block them
    }

    @Test
    void eagerToOneStaysUnloaded() {
        SqlCapture.start();
        List<Crate> eager = qb.from(Crate.class).orderBy(k -> asc(k.getId())).toList();
        int eagerSql = SqlCapture.stop().size();
        assertTrue(eagerSql > 1, "without lazyOthers() the EAGER customers are read too");
        assertTrue(eager.stream().allMatch(k -> util.isLoaded(k, "customer")));

        SqlCapture.start();
        // @start region="lazy-others"
        // the crates only: the customer, mapped EAGER, stays lazy for this query
        List<Crate> crates = qb.from(Crate.class)
                .lazyOthers()
                .orderBy(k -> asc(k.getId()))
                .toList();
        // @end
        List<String> sql = SqlCapture.stop();
        assertEquals(1, sql.size(), "one SQL statement: " + sql);
        assertEquals(List.of("k1", "k2", "k3"), crates.stream().map(Crate::getName).toList());
        assertTrue(crates.stream().noneMatch(k -> util.isLoaded(k, "customer")));
    }

    @Test
    void fetchedToOneIsLoaded() {
        SqlCapture.start();
        // @start region="lazy-others-fetch"
        // the customer is named by fetch, so it is read with a join; other EAGER associations stay lazy
        List<Crate> crates = qb.from(Crate.class)
                .fetch(k -> k.getCustomer())
                .lazyOthers()
                .toList();
        // @end
        List<String> sql = SqlCapture.stop();
        assertEquals(1, sql.size(), "one SQL statement: " + sql);
        assertTrue(sql.getFirst().contains("join"), sql.getFirst());
        assertTrue(crates.stream().allMatch(k -> util.isLoaded(k, "customer")));
        assertTrue(crates.stream().allMatch(k -> k.getCustomer().getName().startsWith("lc")));
    }

    @Test
    void collectionFetchKeepsOthersLazy() {
        SqlCapture.start();
        List<Crate> crates = qb.from(Crate.class).fetch(k -> k.getTags()).lazyOthers()
                .orderBy(k -> asc(k.getId())).toList();
        List<String> sql = SqlCapture.stop();
        assertEquals(2, sql.size(), "the main query and the tags query: " + sql);
        for (Crate k : crates) {
            assertTrue(Hibernate.isInitialized(k.getTags()));
            assertFalse(util.isLoaded(k, "customer"), "the owner query keeps the customer lazy");
        }
        assertEquals(List.of(1, 2, 3), crates.stream().map(k -> k.getTags().size()).toList());
    }

    @Test
    void inverseOneToOneIsJoined() {
        SqlCapture.start();
        List<Locker> eager = qb.from(Locker.class).toList();
        int eagerSql = SqlCapture.stop().size();
        assertEquals(4, eagerSql, "without lazyOthers() each badge is read by its own select");
        assertEquals(3, eager.size());

        SqlCapture.start();
        List<Locker> lockers = qb.from(Locker.class).lazyOthers().orderBy(l -> asc(l.getId())).toList();
        List<String> sql = SqlCapture.stop();
        assertEquals(1, sql.size(), "the inverse one-to-one cannot be lazy, so it is joined: " + sql);
        assertEquals(List.of("b1", "b2", "b3"), lockers.stream().map(l -> l.getBadge().getCode()).toList());
    }

    @Test
    void graphHintConflicts() {
        EntityManager em = emf.createEntityManager();
        try {
            EntityGraph<Crate> graph = em.createEntityGraph(Crate.class);
            for (String name : List.of("jakarta.persistence.fetchgraph", "jakarta.persistence.loadgraph",
                    "javax.persistence.fetchgraph", "javax.persistence.loadgraph")) {
                SqlCapture.start();
                var after = assertThrows(IllegalStateException.class,
                        () -> qb.from(Crate.class).lazyOthers().hint(name, graph).toList());
                var before = assertThrows(IllegalStateException.class,
                        () -> qb.from(Crate.class).hint(name, graph).lazyOthers().toList());
                List<String> sql = SqlCapture.stop();
                assertTrue(after.getMessage().contains("LQL-4065"), after.getMessage());
                assertTrue(before.getMessage().contains("LQL-4065"), before.getMessage());
                assertEquals(List.of(), sql, "no SQL is sent");
            }
        } finally {
            em.close();
        }
    }

    @Test
    void travelsThroughJoinAndSelect() {
        // given before join: the join query keeps it
        List<Crate> joined = qb.from(Crate.class).lazyOthers()
                .join(Customer.class, (k, c) -> k.getCustomer() == c)
                .where((k, c) -> c.getName().startsWith("lc"))
                .toList();
        assertEquals(3, joined.size());
        assertTrue(joined.stream().noneMatch(k -> util.isLoaded(k, "customer")));

        // given before select: the entity in the selected record stays light too
        SqlCapture.start();
        List<CrateRow> rows = qb.from(Crate.class).lazyOthers()
                .select(k -> new CrateRow(k.getId(), k)).toList();
        List<String> sql = SqlCapture.stop();
        assertEquals(1, sql.size(), "one SQL statement: " + sql);
        assertTrue(rows.stream().noneMatch(r -> util.isLoaded(r.crate(), "customer")));
    }

    @Test
    void streamApplies() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            QueryBuilder local = new QueryBuilder(em);
            SqlCapture.start();
            List<Crate> crates;
            try (var stream = local.from(Crate.class).lazyOthers().toStream()) {
                crates = stream.toList();
            }
            List<String> sql = SqlCapture.stop();
            assertEquals(1, sql.size(), "one SQL statement: " + sql);
            assertEquals(3, crates.size());
            assertTrue(crates.stream().noneMatch(k -> util.isLoaded(k, "customer")));
        } finally {
            em.getTransaction().rollback();
            em.close();
        }
    }

    @Test
    void valueOnlySelectIgnores() {
        SqlCapture.start();
        List<String> names = qb.from(Crate.class).lazyOthers().select(k -> k.getName()).toList();
        List<String> sql = SqlCapture.stop();
        assertEquals(1, sql.size(), "one SQL statement: " + sql);
        assertEquals(List.of("k1", "k2", "k3"), names.stream().sorted().toList());
    }

    private void clean() {
        inTransaction(em -> {
            for (String e : List.of("Badge", "Locker")) em.createQuery("delete from " + e).executeUpdate();
            em.createQuery("select k from Crate k", Crate.class).getResultList().forEach(em::remove);
            em.flush();
            em.createQuery("delete from Customer c where c.id > 100 and c.id < 200").executeUpdate();
        });
    }

    private void inTransaction(Consumer<EntityManager> work) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            work.accept(em);
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
