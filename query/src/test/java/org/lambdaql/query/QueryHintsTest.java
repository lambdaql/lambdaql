package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.Session;
import org.lambdaql.Agg;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lambdaql.query.By.asc;

/**
 * Query hints (ROADMAP D86): {@code readOnly()}, {@code fetchSize(n)} and {@code hint(name, value)}, and
 * {@code QueryBuilder.warmUp()}.
 */
@SpringBootTest(classes = QueryHintsTest.Context.class)
@ActiveProfiles("test")
class QueryHintsTest {

    @Autowired
    private EntityManagerFactory emf;

    private QueryBuilder qb;

    record OrderView(Long id, double price) {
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
            for (int i = 1; i <= 4; i++) {
                Order o = new Order();
                o.setPrice(i * 10);
                o.setActive(true);
                em.persist(o);
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    private double priceInDatabase(Long id) {
        EntityManager em = emf.createEntityManager();
        try {
            return em.find(Order.class, id).getPrice();
        } finally {
            em.close();
        }
    }

    @Test
    void readOnly() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            QueryBuilder qb = new QueryBuilder(em);
            // @start region="read-only"
            // entities read only to show them: no snapshot for dirty checking, so changes are not written
            List<Order> rows = qb.from(Order.class)
                    .where(o -> o.isActive())
                    .orderBy(o -> asc(o.getPrice()))
                    .readOnly()
                    .toList();
            // @end
            Session session = em.unwrap(Session.class);
            assertTrue(rows.stream().allMatch(session::isReadOnly));
            rows.getFirst().setPrice(999);
            em.getTransaction().commit();
            assertEquals(10.0, priceInDatabase(rows.getFirst().getId()));      // the read-only change is not written
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
        // without readOnly (a new persistence context): the change is written
        EntityManager other = emf.createEntityManager();
        try {
            other.getTransaction().begin();
            Order writable = new QueryBuilder(other).from(Order.class).where(o -> o.getPrice() == 40).toList().getFirst();
            assertFalse(other.unwrap(Session.class).isReadOnly(writable));
            writable.setPrice(400);
            other.getTransaction().commit();
            assertEquals(400.0, priceInDatabase(writable.getId()));
        } finally {
            if (other.getTransaction().isActive()) other.getTransaction().rollback();
            other.close();
        }
    }

    @Test
    void readOnlyBeforeJoin() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            Customer customer = new Customer(1, "c1", null);
            em.persist(customer);
            for (Order o : em.createQuery("select o from Order o", Order.class).getResultList()) o.setCustomer(customer);
            em.flush();
            em.clear();
            // a hint given before the join is used by the join query and its steps (D86)
            QueryBuilder qb = new QueryBuilder(em);
            List<Order> rows = qb.from(Order.class).readOnly()
                    .join(Customer.class, (o, c) -> o.getCustomer() == c)
                    .toList();
            Session session = em.unwrap(Session.class);
            assertEquals(4, rows.size());
            assertTrue(rows.stream().allMatch(session::isReadOnly));
            List<Order> sorted = qb.from(Order.class).readOnly()
                    .join(Customer.class, (o, c) -> o.getCustomer() == c)
                    .join(Order.class, (o, c, p) -> p.getId() == o.getId())
                    .orderBy((o, c, p) -> asc(o.getPrice()))
                    .toList();
            assertEquals(4, sorted.size());
            assertTrue(sorted.stream().allMatch(session::isReadOnly));
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    @Test
    void hintsGoToEveryStep() {
        // a hint given at the where step is used after orderBy, select and join
        assertEquals(Map.of(QueryHints.READ_ONLY, true),
                qb.from(Order.class).readOnly().orderBy(o -> asc(o.getId())).hints().asMap());
        assertEquals(Map.of(QueryHints.READ_ONLY, true),
                qb.from(Order.class).readOnly().select(o -> new OrderView(o.getId(), o.getPrice())).hints().asMap());
        assertEquals(Map.of(QueryHints.FETCH_SIZE, 50),
                qb.from(Order.class).join(Customer.class, (o, c) -> o.getCustomer() == c).fetchSize(50)
                        .orderBy((o, c) -> asc(o.getId())).hints().asMap());
        assertEquals(Map.of(QueryHints.READ_ONLY, true), qb.from(Order.class).readOnly()
                .join(Customer.class, (o, c) -> o.getCustomer() == c).orderBy((o, c) -> asc(o.getId())).hints().asMap());
        assertEquals(Map.of(QueryHints.READ_ONLY, true), qb.from(Order.class).readOnly()
                .groupBy(o -> o.isActive()).select(o -> new OrderView(null, Agg.sum(o.getPrice()))).hints().asMap());
    }

    @Test
    void hints() {
        List<Double> prices;
        // @start region="hints"
        // the JDBC fetch size for a large read, and any JPA hint: here a time limit in milliseconds
        try (Stream<Order> rows = qb.from(Order.class)
                .orderBy(o -> asc(o.getPrice()))
                .fetchSize(500)
                .hint("jakarta.persistence.query.timeout", 5000)
                .toStream()) {
            prices = rows.map(Order::getPrice).toList();
        }
        // @end
        assertEquals(List.of(10.0, 20.0, 30.0, 40.0), prices);
        assertEquals(4, qb.from(Order.class).fetchSize(2).toList().size());
        assertEquals(4L, qb.from(Order.class).hint("jakarta.persistence.query.timeout", 5000).count());
        assertTrue(qb.from(Order.class).readOnly().exists());
        assertEquals("LQL-4055", code(assertThrows(IllegalArgumentException.class,
                () -> qb.from(Order.class).fetchSize(0)).getMessage()));
        assertThrows(NullPointerException.class, () -> qb.from(Order.class).hint(null, 1));
    }

    @Test
    void warmUp() {
        // @start region="warm-up"
        // when the application starts: loads the HQL parser and the lambda analysis, sends nothing to the database
        new QueryBuilder(emf).warmUp();
        // @end
        assertEquals(4, qb.from(Order.class).toList().size());
    }

    private static String code(String message) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("LQL-\\d{4}").matcher(message);
        return m.find() ? m.group() : message;
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
