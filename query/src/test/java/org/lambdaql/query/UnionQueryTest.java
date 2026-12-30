package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lambdaql.Agg;
import org.lambdaql.exception.LambdaQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.lambdaql.query.By.asc;
import static org.lambdaql.query.By.desc;

/**
 * {@code union all} and {@code union} (ROADMAP D97): the rows of two or more value queries with the same row type.
 * Each test checks the rows against the seeded data.
 */
@SpringBootTest(classes = UnionQueryTest.Context.class)
@ActiveProfiles("test")
class UnionQueryTest {

    /** One line of a list with rows of two tables. */
    record Entry(String kind, Long id, String text) {
    }

    /** One amount. */
    record Amount(Integer customerId, double amount) {
    }

    @Autowired
    private EntityManagerFactory emf;

    private QueryBuilder qb;
    private final List<Long> ids = new ArrayList<>();

    @BeforeEach
    void seed() {
        qb = new QueryBuilder(emf);
        ids.clear();
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            for (String e : List.of("Item", "Order", "Customer")) em.createQuery("delete from " + e).executeUpdate();
            Customer kim = new Customer(1, "Kim", null), lee = new Customer(2, "Lee", null);
            em.persist(kim);
            em.persist(lee);
            Object[][] rows = {{50.0, kim, "a", 1}, {150.0, kim, "b", 2}, {250.0, lee, "c", 1}, {50.0, kim, null, 2}};
            for (Object[] r : rows) {
                Order o = new Order();
                o.setStatus(((Integer) r[3]).shortValue());
                o.setPrice((Double) r[0]);
                o.setCustomer((Customer) r[1]);
                o.setDescription((String) r[2]);
                o.setCnt((Integer) r[3]);
                em.persist(o);
                ids.add(o.getId());
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    @Test
    void unionAll() {
        double min = 100;
        // @start region="union-all"
        // orders over a price and all customers in one list
        UnionQuery<Entry> q = qb.from(Order.class).where(o -> o.getPrice() > min)
                .select(o -> new Entry("order", o.getId(), o.getDescription()))
                .unionAll(qb.from(Customer.class).select(c -> new Entry("customer", (long) c.getId(), c.getName())));
        // Customer.id is an int column: the cast gives both queries the same type
        assertEquals("select 'order', cast(d0.id as Long), d0.description from Order d0 where d0.price > :p1"
                + " union all select 'customer', cast(d0.id as Long), d0.name from Customer d0", q.toHql().hql());
        // @end
        assertEquals(Map.of("p1", 100.0), q.toHql().parameters());
        assertEquals(List.of("customer:1:Kim", "customer:2:Lee", "order:" + ids.get(1) + ":b", "order:" + ids.get(2) + ":c"),
                q.toList().stream().map(e -> e.kind() + ":" + e.id() + ":" + e.text()).sorted().toList());
        assertEquals(4, q.toSet().size());
    }

    @Test
    void sortedAndPaged() {
        // @start region="union-order"
        // sort, filter and page the rows of both queries
        UnionQuery<Amount> amounts = qb.from(Order.class).where(o -> o.getStatus() == 1)
                .select(o -> new Amount(o.getCustomer().getId(), o.getPrice()))
                .unionAll(qb.from(Order.class).where(o -> o.getStatus() == 2)
                        .select(o -> new Amount(o.getCustomer().getId(), o.getPrice() * 2)));
        DerivedQuery<Amount> q = qb.from(amounts)
                .where(a -> a.amount() >= 100)
                .orderBy(a -> desc(a.amount()))
                .limit(2);
        // @end
        assertEquals("select e0.customerId, e0.amount from (select d0.customer.id as customerId, d0.price as amount from Order d0 where d0.status = 1"
                + " union all select d0.customer.id as customerId, (d0.price * 2.0) as amount from Order d0 where d0.status = 2) e0"
                + " where e0.amount >= 100.0 order by e0.amount desc nulls last", q.toHql().hql());
        assertEquals(List.of(new Amount(1, 300), new Amount(2, 250)), q.toList());
        assertEquals(3, qb.from(amounts).where(a -> a.amount() >= 100).count());
        assertEquals(700.0, qb.from(amounts).select(a -> Agg.sum(a.amount())).one().orElseThrow());
    }

    @Test
    void repeats() {
        // @start region="union-three"
        // the same rows twice: union all keeps them, union writes each row once
        ValueQuery<Amount> all = qb.from(Order.class).select(o -> new Amount(o.getCustomer().getId(), o.getPrice()));
        assertEquals(12, all.unionAll(all).unionAll(all).toList().size());
        assertEquals(3, all.union(all).toList().size());
        // @end
        // as in SQL, union removes the repeats of all rows before it; union all after it adds rows again
        assertEquals(3, all.unionAll(all).union(all).toList().size());
        assertEquals(7, all.union(all).unionAll(all).toList().size());
    }

    @Test
    void cte() {
        // @start region="union-cte"
        // a union as a CTE, joined to the customers
        Cte<Amount> amounts = qb.with(qb.from(Order.class).where(o -> o.getStatus() == 1)
                .select(o -> new Amount(o.getCustomer().getId(), o.getPrice()))
                .unionAll(qb.from(Order.class).where(o -> o.getStatus() == 2)
                        .select(o -> new Amount(o.getCustomer().getId(), 1.0))));
        List<String> names = qb.from(Customer.class)
                .join(amounts, (c, a) -> a.customerId().equals(c.getId()))
                .where((c, a) -> a.amount() > 40)
                .orderBy((c, a) -> asc(c.getName()))
                .select((c, a) -> c.getName())
                .toList();
        // @end
        assertEquals(List.of("Kim", "Lee"), names);
        // queries that read a CTE as the source of another table
        ValueQuery<Amount> doubled = qb.from(Order.class).select(o -> new Amount(o.getCustomer().getId(), o.getPrice()));
        Cte<Amount> plain = qb.with(doubled);
        ValueQuery<Amount> fromPlain = qb.from(plain).where(a -> a.amount() < 100).select(a -> new Amount(a.customerId(), a.amount()));
        assertEquals("with t as (select d0.customer.id as customerId, d0.price as amount from Order d0) select e0.customerId, e0.amount"
                + " from (select d0.customerId as customerId, d0.amount as amount from t d0 where d0.amount < 100.0) e0", qb.from(fromPlain).toHql().hql());
        assertEquals(2, qb.from(fromPlain).count());
        assertEquals(4, fromPlain.unionAll(fromPlain).toList().size());
        assertEquals(4, qb.from(fromPlain.unionAll(fromPlain)).count());
        // on H2 a union CTE inside a derived table is written as a derived table (a Hibernate defect loses its conditions)
        ValueQuery<Amount> high = qb.from(amounts).where(a -> a.amount() > 40).select(a -> new Amount(a.customerId(), a.amount()));
        assertEquals(4, high.unionAll(high).toList().size());
        assertEquals(4, qb.from(high.unionAll(high)).count());
    }

    @Test
    void columnTypes() {
        // one query has no text: NULL gets the type of the row
        UnionQuery<Entry> nulls = qb.from(Order.class).select(o -> new Entry("order", o.getId(), null))
                .unionAll(qb.from(Customer.class).select(c -> new Entry("customer", null, c.getName())));
        assertEquals(6, nulls.toList().size());
        assertEquals(4, qb.from(nulls).where(e -> e.text() == null).count());
        // single values, and sum(int column), which is a Long in Hibernate
        assertEquals(List.of("Kim", "Lee", "a", "b", "c"), qb.from(Order.class).where(o -> o.getDescription() != null).select(o -> o.getDescription())
                .unionAll(qb.from(Customer.class).select(c -> c.getName())).toList().stream().sorted().toList());
        List<Integer> numbers = qb.from(Order.class).select(o -> Agg.sum(o.getCnt())).unionAll(qb.from(Customer.class).select(c -> c.getId())).toList();
        assertEquals(9, numbers.stream().mapToInt(Integer::intValue).sum());
        // a captured value as a column
        String kind = "captured";
        assertEquals(6, qb.from(Order.class).select(o -> new Entry(kind, o.getId(), "x"))
                .unionAll(qb.from(Customer.class).select(c -> new Entry("customer", (long) c.getId(), c.getName()))).toList().size());
    }

    @Test
    void limitInOneQuery() {
        // a query with an order and a limit of its own is in parentheses
        UnionQuery<Amount> q = qb.from(Order.class).orderBy(o -> desc(o.getPrice()).asc(o.getId()))
                .select(o -> new Amount(o.getCustomer().getId(), o.getPrice())).limit(1)
                .unionAll(qb.from(Order.class).orderBy(o -> asc(o.getPrice()).asc(o.getId()))
                        .select(o -> new Amount(o.getCustomer().getId(), o.getPrice())).limit(1));
        assertEquals(List.of(50.0, 250.0), q.toList().stream().map(Amount::amount).sorted().toList());
        assertEquals(2, qb.from(q).count());
    }

    /** A row with a second constructor. */
    record Two(Long id, String text) {
        Two(Long id) {
            this(id, "");
        }
    }

    @Test
    void refused() {
        assertEquals("LQL-3082", assertThrows(LambdaQLException.class, () -> qb.from(Order.class).select(o -> new Two(o.getId(), o.getDescription()))
                .unionAll(qb.from(Order.class).select(o -> new Two(o.getId())))).code());
        assertEquals("LQL-3071", assertThrows(LambdaQLException.class, () -> qb.from(Order.class).select(o -> o.getCustomer())
                .unionAll(qb.from(Order.class).select(o -> o.getCustomer()))).code());
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
