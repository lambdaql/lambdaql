package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lambdaql.Agg;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Entities as select values (ROADMAP D70): {@code select(o -> o)}, a joined entity {@code select((o, c) -> c)} and
 * several entities in one record {@code select((o, c) -> new OrderWithCustomer(o, c))}. Each test checks the HQL and
 * compares the rows with the same answer computed in Java.
 */
@SpringBootTest(classes = SelectEntityTest.Context.class)
@ActiveProfiles("test")
class SelectEntityTest {

    @Autowired
    private EntityManagerFactory emf;

    private QueryBuilder qb;
    private List<Order> all;

    @BeforeEach
    void seed() {
        qb = new QueryBuilder(emf);
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            for (String e : List.of("Item", "Order", "Customer")) {
                em.createQuery("delete from " + e).executeUpdate();
            }
            Customer kim = customer(em, 1, "Kim");
            Customer lee = customer(em, 2, "Lee");
            Customer[] owners = {kim, kim, lee, null};
            for (int i = 0; i < owners.length; i++) {
                Order o = new Order();
                o.setPrice(100.0 * (i + 1));
                o.setCustomer(owners[i]);
                em.persist(o);
            }
            em.getTransaction().commit();
            all = em.createQuery("select o from Order o left join fetch o.customer order by o.id", Order.class).getResultList();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    private static Customer customer(EntityManager em, int id, String name) {
        Customer c = new Customer();
        c.setId(id);
        c.setName(name);
        em.persist(c);
        return c;
    }

    /** An order and its customer, both entities. */
    record OrderWithCustomer(Order order, Customer customer) {
    }

    @Test
    void wholeEntity() {
        // @start region="select-self"
        // o -> o selects the entity itself: the same rows as toList()
        ValueQuery<Order> q = qb.from(Order.class).where(o -> o.getPrice() > 150).select(o -> o);
        // @end
        assertEquals("select e0 from Order e0 where e0.price > 150.0", q.toHql().hql());
        assertEquals(all.stream().filter(o -> o.getPrice() > 150).map(Order::getId).toList(),
                q.toList().stream().map(Order::getId).sorted().toList());
    }

    @Test
    void joinedEntity() {
        // @start region="select-joined"
        // the customers that have an order, through an explicit join; Hibernate returns each entity once
        ValueQuery<Customer> q = qb.from(Order.class)
                .join(Customer.class, (o, c) -> o.getCustomer().getId() == c.getId())
                .select((o, c) -> c);
        // @end
        assertEquals("select e1 from Order e0 join Customer e1 on e0.customer.id = e1.id", q.toHql().hql());
        List<String> expected = all.stream().map(Order::getCustomer).filter(Objects::nonNull).map(Customer::getName).distinct().sorted().toList();
        assertEquals(expected, q.toList().stream().map(Customer::getName).sorted().toList());
    }

    @Test
    void severalEntities() {
        // @start region="select-entities"
        // an order and its customer together; with leftJoin an order without a customer has null
        ValueQuery<OrderWithCustomer> q = qb.from(Order.class)
                .leftJoin(Customer.class, (o, c) -> o.getCustomer().getId() == c.getId())
                .select((o, c) -> new OrderWithCustomer(o, c));
        // @end
        assertEquals("select e0, e1 from Order e0 left join Customer e1 on e0.customer.id = e1.id", q.toHql().hql());
        List<OrderWithCustomer> rows = new ArrayList<>(q.toList());
        rows.sort(Comparator.comparing(r -> r.order().getId()));
        assertEquals(all.size(), rows.size());
        for (int i = 0; i < all.size(); i++) {
            assertEquals(all.get(i).getId(), rows.get(i).order().getId());
            Customer c = all.get(i).getCustomer();
            if (c == null) assertNull(rows.get(i).customer());
            else assertEquals(c.getId(), rows.get(i).customer().getId());
        }
        // the same row is the same object: the customer of two orders is one Customer
        List<OrderWithCustomer> kims = rows.stream().filter(r -> r.customer() != null && r.customer().getId() == 1).toList();
        assertSame(kims.get(0).customer(), kims.get(1).customer());
    }

    /** The price of an order and its customer. */
    record PriceAndCustomer(double price, Customer customer) {
    }

    /** A customer and the number of its orders. */
    record CustomerCount(Customer customer, long count) {
    }

    /** The customer names of entities, sorted, with null first. */
    private static List<String> names(List<Customer> customers) {
        return customers.stream().map(c -> c == null ? null : c.getName())
                .sorted(Comparator.nullsFirst(Comparator.naturalOrder())).toList();
    }

    @Test
    void associationPathIsALeftJoin() {
        // @start region="select-association"
        // a selected association is a left join: an order without a customer gives null (J1)
        ValueQuery<Customer> q = qb.from(Order.class).select(o -> o.getCustomer());
        // @end
        assertEquals("select j1 from Order e0 left join e0.customer j1", q.toHql().hql());
        // Hibernate returns each selected entity once (D70), null too: Kim, Lee and one null for the order without one
        assertEquals(java.util.Arrays.asList(null, "Kim", "Lee"), names(q.toList()));
        assertEquals(java.util.Arrays.asList(null, "Kim", "Lee"), names(q.distinct().toList()));
        // the subquery below reads the foreign key column, so a NULL never comes into the IN list
        assertEquals("select e0 from Order e0 where e0.customer in (select s1.customer from Order s1 where s1.price > 150.0)",
                qb.from(Order.class).where((o, sub) -> sub.from(Order.class).where(x -> x.getPrice() > 150)
                        .select(x -> x.getCustomer()).contains(o.getCustomer())).toHql().hql());
    }

    @Test
    void associationInARecord() {
        // @start region="select-association-record"
        // every order is a row; the order without a customer has customer = null
        ValueQuery<PriceAndCustomer> q = qb.from(Order.class).select(o -> new PriceAndCustomer(o.getPrice(), o.getCustomer()));
        // @end
        assertEquals("select e0.price, j1 from Order e0 left join e0.customer j1", q.toHql().hql());
        List<PriceAndCustomer> rows = new ArrayList<>(q.toList());
        rows.sort(Comparator.comparingDouble(PriceAndCustomer::price));
        assertEquals(all.size(), rows.size());
        for (int i = 0; i < all.size(); i++) {
            Customer c = all.get(i).getCustomer();
            if (c == null) assertNull(rows.get(i).customer());
            else assertEquals(c.getId(), rows.get(i).customer().getId());
        }
    }

    @Test
    void associationAfterAWhereJoin() {
        // the where condition joins the customer already: select uses that join (R24), no second join
        ValueQuery<Customer> q = qb.from(Order.class).where(o -> o.getCustomer().getName().equals("Kim")).select(o -> o.getCustomer());
        assertEquals("select j1 from Order e0 join e0.customer j1 where j1.name = 'Kim'", q.toHql().hql());
        assertEquals(List.of("Kim"), names(q.toList()));
        // a required association (optional = false) stays an inner join (A4)
        assertEquals("select j1 from OrderLine e0 join e0.order j1", qb.from(OrderLine.class).select(l -> l.getOrder()).toHql().hql());
    }

    @Test
    void groupedByAssociation() {
        // @start region="group-by-association"
        // a group per customer, and one group for the orders without a customer (customer = null)
        ValueQuery<CustomerCount> q = qb.from(Order.class)
                .groupBy(o -> o.getCustomer())
                .select(o -> new CustomerCount(o.getCustomer(), Agg.count()));
        // @end
        assertEquals("select j1, count(*) from Order e0 left join e0.customer j1 group by e0.customer", q.toHql().hql());
        List<String> groups = q.toList().stream()
                .map(r -> (r.customer() == null ? null : r.customer().getName()) + "=" + r.count()).sorted().toList();
        assertEquals(List.of("Kim=2", "Lee=1", "null=1"), groups);
        // the same groups as counting alone, which groups by the foreign key column
        assertEquals(3, qb.from(Order.class).groupBy(o -> o.getCustomer()).select(o -> Agg.count()).toList().size());
    }

    @Test
    void insertSelectCopiesTheForeignKey() {
        // insert ... select copies the foreign key column: no join, the order without a customer is copied too
        ExecutableInsert<Order> i = qb.insert(Order.class).from(Order.class)
                .select((n, o) -> { n.setPrice(o.getPrice()); n.setCustomer(o.getCustomer()); });
        assertEquals("insert into Order (price, customer) select e0.price, e0.customer from Order e0", i.toHql().get(0).hql());
    }

    @Test
    void notInADerivedTable() {
        // a derived table or CTE has value columns: a row that holds entities is rejected
        ValueQuery<OrderWithCustomer> rows = qb.from(Order.class)
                .leftJoin(Customer.class, (o, c) -> o.getCustomer().getId() == c.getId())
                .select((o, c) -> new OrderWithCustomer(o, c));
        org.lambdaql.exception.LambdaQLException e = org.junit.jupiter.api.Assertions.assertThrows(org.lambdaql.exception.LambdaQLException.class,
                () -> qb.from(rows));
        assertEquals("LQL-3071", e.code());
    }

    /** The total price of a customer's orders. */
    record Total(Integer customerId, Double total) {
    }

    @Test
    void entityNextToACte() {
        // @start region="select-entity-cte"
        // the CTE has values only (customer id, total); the outer query joins it to the entity and selects the entity
        Cte<Total> totals = qb.with(qb.from(Order.class)
                .where(o -> o.getCustomer() != null)
                .groupBy(o -> o.getCustomer().getId())
                .select(o -> new Total(o.getCustomer().getId(), Agg.sum(o.getPrice()))));
        ValueQuery<Customer> big = qb.from(Customer.class)
                .join(totals, (c, t) -> t.customerId().equals(c.getId()))
                .where((c, t) -> t.total() > 250)
                .select((c, t) -> c);
        // @end
        assertEquals("with t as (select d0.customer.id as customerId, sum(d0.price) as total from Order d0"
                + " where d0.customer is not null group by d0.customer.id)"
                + " select e0 from Customer e0 join t e1 on e1.customerId = e0.id where e1.total > 250.0", big.toHql().hql());
        // Kim: 100 + 200, Lee: 300
        assertEquals(List.of("Kim", "Lee"), big.toList().stream().map(Customer::getName).sorted().toList());
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
