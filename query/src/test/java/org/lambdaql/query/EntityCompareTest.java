package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lambdaql.exception.LambdaQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * An entity compared with an entity is compared by the id (ROADMAP D82).
 * Each test checks the HQL and compares the rows with the same test run in Java on the ids.
 */
@SpringBootTest(classes = EntityCompareTest.Context.class)
@ActiveProfiles("test")
class EntityCompareTest {

    @Autowired
    private EntityManagerFactory emf;

    private QueryBuilder qb;
    private Customer kim;
    private Customer lee;
    private List<Order> orders;
    private List<Item> items;

    @BeforeEach
    void seed() {
        qb = new QueryBuilder(emf);
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            for (String e : List.of("Item", "Order", "Customer")) em.createQuery("delete from " + e).executeUpdate();
            kim = new Customer(1, "Kim", null);
            lee = new Customer(2, "Lee", null);
            em.persist(kim);
            em.persist(lee);
            List<Order> saved = new ArrayList<>();
            for (Customer c : new Customer[]{kim, kim, lee, null}) {
                Order o = new Order();
                o.setStatus((short) 1);
                o.setCustomer(c);
                em.persist(o);
                saved.add(o);
            }
            for (int at : new int[]{0, 0, 2, 3}) {
                Item i = new Item();
                i.setOrder(saved.get(at));
                i.setQty(1);
                em.persist(i);
            }
            em.getTransaction().commit();
            orders = em.createQuery("select o from Order o left join fetch o.customer", Order.class).getResultList();
            items = em.createQuery("select i from Item i join fetch i.order o left join fetch o.customer", Item.class)
                    .getResultList();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    private static Integer customerId(Order o) {
        return o.getCustomer() == null ? null : o.getCustomer().getId();
    }

    private List<Long> javaOrders(Predicate<Order> test) {
        return orders.stream().filter(test).map(Order::getId).sorted(Comparator.naturalOrder()).toList();
    }

    private static List<Long> ids(List<Order> list) {
        return list.stream().map(Order::getId).sorted(Comparator.naturalOrder()).toList();
    }

    @Test
    void captured() {
        Customer c = kim;
        // @start region="entity-captured"
        // an entity compared with a captured entity: compared by the id, with no join
        SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getCustomer() == c);
        assertEquals("select e0 from Order e0 where e0.customer = :p1", q.toHql().hql());
        // equals and Objects.equals give the same query
        assertEquals("select e0 from Order e0 where e0.customer = :p1",
                qb.from(Order.class).where(o -> o.getCustomer().equals(c)).toHql().hql());
        assertEquals("select e0 from Order e0 where e0.customer = :p1",
                qb.from(Order.class).where(o -> Objects.equals(o.getCustomer(), c)).toHql().hql());
        // @end
        assertEquals(javaOrders(o -> Objects.equals(customerId(o), 1)), ids(q.toList()));
    }

    @Test
    void notEqual() {
        Customer c = kim;
        // @start region="entity-not-equal"
        // != follows the SQL meaning: an order without a customer is not returned
        SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getCustomer() != c);
        assertEquals("select e0 from Order e0 where e0.customer <> :p1", q.toHql().hql());
        // @end
        assertEquals(javaOrders(o -> customerId(o) != null && customerId(o) != 1), ids(q.toList()));
    }

    @Test
    void nullValues() {
        // null written in the lambda: is null
        SelectQuery<Order> none = qb.from(Order.class).where(o -> o.getCustomer() == null);
        assertEquals("select e0 from Order e0 where e0.customer is null", none.toHql().hql());
        assertEquals(javaOrders(o -> o.getCustomer() == null), ids(none.toList()));
        // a captured null: bound as NULL, the SQL meaning (no row), the same as any other value
        Customer missing = null;
        SelectQuery<Order> nulled = qb.from(Order.class).where(o -> o.getCustomer() == missing);
        assertEquals("select e0 from Order e0 where e0.customer = :p1", nulled.toHql().hql());
        assertEquals(List.of(), nulled.toList());
    }

    @Test
    void joined() {
        // @start region="entity-join"
        // the entity of a join compared with an association
        SelectJoinQuery<Order, Customer> q = qb.from(Order.class)
                .join(Customer.class, (o, c) -> o.getCustomer() == c)
                .where((o, c) -> c.getName().equals("Kim"));
        assertEquals("select e0 from Order e0 join Customer e1 on e0.customer = e1 where e1.name = 'Kim'",
                q.toHql().hql());
        // @end
        assertEquals(javaOrders(o -> Objects.equals(customerId(o), 1)), ids(q.toList()));
    }

    @Test
    void twoPaths() {
        Customer c = lee;
        // @start region="entity-paths"
        // two associations compared with each other, and the entity of the query itself
        SelectQuery<Item> q = qb.from(Item.class).where(i -> i.getOrder().getCustomer() == c);
        assertEquals("select e0 from Item e0 join e0.order j1 where j1.customer = :p1", q.toHql().hql());

        SelectQuery<Customer> self = qb.from(Customer.class).where(x -> x == c);
        assertEquals("select e0 from Customer e0 where e0 = :p1", self.toHql().hql());
        // @end
        assertEquals(items.stream().filter(i -> Objects.equals(customerId(i.getOrder()), 2)).map(Item::getId).sorted().toList(),
                q.toList().stream().map(Item::getId).sorted().toList());
        assertEquals(List.of(2), self.toList().stream().map(Customer::getId).toList());

        SelectJoinQuery<Item, Order> pair = qb.from(Item.class)
                .join(Order.class, (i, o) -> i.getOrder().getCustomer() == o.getCustomer());
        assertEquals("select e0 from Item e0 left join e0.order j1 join Order e1 on j1.customer = e1.customer", pair.toHql().hql());
        // each item with every order of the same customer; an order without a customer matches nothing
        long expected = items.stream().mapToLong(i -> orders.stream()
                .filter(o -> customerId(i.getOrder()) != null && Objects.equals(customerId(i.getOrder()), customerId(o)))
                .count()).sum();
        assertEquals(expected, pair.count());
    }

    @Test
    void notPersisted() {
        // an entity with an assigned id that was never saved: compared by the id, no row has it
        Customer fresh = new Customer(99, "New", null);
        SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getCustomer() == fresh);
        assertEquals("select e0 from Order e0 where e0.customer = :p1", q.toHql().hql());
        assertEquals(List.of(), q.toList());
        // an entity whose generated id is still null: refused before Hibernate binds it
        Order unsaved = new Order();
        SelectQuery<Item> q2 = qb.from(Item.class).where(i -> i.getOrder() == unsaved);
        assertEquals("LQL-4048", assertThrows(LambdaQLException.class, q2::toList).code());
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
