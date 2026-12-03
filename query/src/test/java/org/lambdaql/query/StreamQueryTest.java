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

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lambdaql.query.By.asc;

/**
 * {@code toStream()} reads the same rows as {@code toList()}, in the same order (ROADMAP D85).
 */
@SpringBootTest(classes = StreamQueryTest.Context.class)
@ActiveProfiles("test")
class StreamQueryTest {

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

    private static List<Long> ids(List<Order> rows) {
        return rows.stream().map(Order::getId).toList();
    }

    @Test
    void sameRowsAsList() {
        List<Double> prices = new ArrayList<>();
        // @start region="to-stream"
        // the rows are read while the stream is used; close it after use (it holds a database cursor)
        try (Stream<Order> rows = qb.from(Order.class)
                .where(o -> o.isActive())
                .orderBy(o -> asc(o.getPrice()))
                .toStream()) {
            rows.forEach(o -> prices.add(o.getPrice()));
        }
        // @end
        assertEquals(List.of(10.0, 30.0, 50.0), prices);

        try (Stream<Order> rows = qb.from(Order.class).where(o -> o.isActive()).toStream()) {
            assertEquals(ids(qb.from(Order.class).where(o -> o.isActive()).toList()).stream().sorted().toList(),
                    rows.map(Order::getId).sorted().toList());
        }
        // limit and offset
        try (Stream<Order> rows = qb.from(Order.class).orderBy(o -> asc(o.getPrice())).limit(2).offset(1).toStream()) {
            assertEquals(ids(qb.from(Order.class).orderBy(o -> asc(o.getPrice())).limit(2).offset(1).toList()),
                    rows.map(Order::getId).toList());
        }
        // selected values
        try (Stream<OrderView> rows = qb.from(Order.class).orderBy(o -> asc(o.getPrice()))
                .select(o -> new OrderView(o.getId(), o.getPrice())).toStream()) {
            assertEquals(qb.from(Order.class).orderBy(o -> asc(o.getPrice()))
                    .select(o -> new OrderView(o.getId(), o.getPrice())).toList(), rows.toList());
        }
        // keyset paging backwards: the rows keep the query order
        List<Order> whole = qb.from(Order.class).orderBy(o -> asc(o.getPrice())).limit(100).toList();
        try (Stream<Order> rows = qb.from(Order.class).orderBy(o -> asc(o.getPrice())).before(whole.get(4)).limit(2).toStream()) {
            assertEquals(ids(whole.subList(2, 4)), rows.map(Order::getId).toList());
        }
        // limit(0): no row
        try (Stream<Order> rows = qb.from(Order.class).orderBy(o -> asc(o.getPrice())).limit(0).toStream()) {
            assertEquals(0, rows.count());
        }
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
