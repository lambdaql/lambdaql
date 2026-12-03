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
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.lambdaql.query.By.asc;
import static org.lambdaql.query.By.desc;

/**
 * Keyset paging: {@code after}, {@code before}, {@code afterKeys} and {@code beforeKeys} (ROADMAP D83).
 * Each order is read page by page, forwards and backwards, and the rows must be the same as one paged read of the
 * whole order (with the same id tie-breaker). The data has equal keys and NULL keys.
 */
@SpringBootTest(classes = KeysetPagingTest.Context.class)
@ActiveProfiles("test")
class KeysetPagingTest {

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
            Customer kim = new Customer(1, "Kim", null);
            Customer lee = new Customer(2, "Lee", null);
            em.persist(kim);
            em.persist(lee);
            double[] price = {10, 10, 20, 20, 20, 30, 30, 40, 50};
            String[] description = {null, "a", "b", null, "a", "b", null, "c", "a"};
            Double[] total = {null, 1.0, 2.0, null, 1.0, null, 3.0, 2.0, null};
            Integer[] cnt = {1, null, 2, 1, null, 2, 3, null, 1};
            Customer[] customer = {kim, null, lee, kim, null, lee, kim, null, lee};
            for (int i = 0; i < price.length; i++) {
                Order o = new Order();
                o.setPrice(price[i]);
                o.setDescription(description[i]);
                o.setTotal(total[i]);
                o.setCnt(cnt[i]);
                o.setCustomer(customer[i]);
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

    /**
     * Reads the whole order in pages of two with {@code after}, and backwards from the last row with {@code before},
     * and compares both with one read of the whole order.
     */
    private void walk(Supplier<OrderedSelectQuery<Order>> query) {
        List<Order> whole = query.get().limit(100).toList();
        List<Long> all = ids(whole);
        assertEquals(9, all.size());

        List<Long> forward = new ArrayList<>();
        List<Order> page = query.get().limit(2).toList();
        while (!page.isEmpty()) {
            forward.addAll(ids(page));
            page = query.get().after(page.getLast()).limit(2).toList();
        }
        assertEquals(all, forward, query.get().after(whole.getFirst()).toHql().hql());

        List<Long> backward = new ArrayList<>(List.of(whole.getLast().getId()));
        page = query.get().before(whole.getLast()).limit(2).toList();
        while (!page.isEmpty()) {
            backward.addAll(0, ids(page));
            page = query.get().before(page.getFirst()).limit(2).toList();
        }
        assertEquals(all, backward, query.get().before(whole.getLast()).toHql().hql());
    }

    @Test
    void after() {
        OrderedSelectQuery<Order> first = qb.from(Order.class).orderBy(o -> asc(o.getPrice())).limit(3);
        List<Order> page1 = first.toList();
        // @start region="keyset-after"
        // the next page: the rows after the last row of the page before
        OrderedSelectQuery<Order> next = qb.from(Order.class)
                .orderBy(o -> asc(o.getPrice()))
                .after(page1.getLast())
                .limit(3);
        assertEquals("select e0 from Order e0 where e0.price >= :p1 and (e0.price > :p1 or e0.id > :p2)"
                + " order by e0.price asc, e0.id asc", next.toHql().hql());
        // @end
        List<Order> whole = qb.from(Order.class).orderBy(o -> asc(o.getPrice())).limit(100).toList();
        assertEquals(ids(whole.subList(3, 6)), ids(next.toList()));
    }

    @Test
    void before() {
        List<Order> whole = qb.from(Order.class).orderBy(o -> asc(o.getPrice())).limit(100).toList();
        Order firstOfPage3 = whole.get(6);
        // @start region="keyset-before"
        // the page before: the rows just before the first row of a page, still in the query order
        OrderedSelectQuery<Order> previous = qb.from(Order.class)
                .orderBy(o -> asc(o.getPrice()))
                .before(firstOfPage3)
                .limit(3);
        assertEquals("select e0 from Order e0 where e0.price <= :p1 and (e0.price < :p1 or e0.id < :p2)"
                + " order by e0.price desc, e0.id desc", previous.toHql().hql());
        // @end
        assertEquals(ids(whole.subList(3, 6)), ids(previous.toList()));
        // offset counts from the place backwards; first() is the first row before the place in the query order
        assertEquals(ids(whole.subList(1, 4)), ids(qb.from(Order.class).orderBy(o -> asc(o.getPrice()))
                .before(firstOfPage3).limit(3).offset(2).toList()));
        assertEquals(whole.getFirst().getId(), qb.from(Order.class).orderBy(o -> asc(o.getPrice()))
                .before(firstOfPage3).first().orElseThrow().getId());
    }

    @Test
    void keys() {
        List<Order> whole = qb.from(Order.class).orderBy(o -> asc(o.getPrice())).limit(100).toList();
        double price = whole.get(2).getPrice();
        long id = whole.get(2).getId();
        // @start region="keyset-keys"
        // the place given by values, for example from a request: one value per sort key, and the id last
        OrderedSelectQuery<Order> next = qb.from(Order.class)
                .orderBy(o -> asc(o.getPrice()))
                .afterKeys(price, id)
                .limit(3);
        assertEquals("select e0 from Order e0 where e0.price >= :p1 and (e0.price > :p1 or e0.id > :p2)"
                + " order by e0.price asc, e0.id asc", next.toHql().hql());

        OrderedSelectQuery<Order> previous = qb.from(Order.class)
                .orderBy(o -> asc(o.getPrice()))
                .beforeKeys(price, id)
                .limit(3);
        // @end
        assertEquals(ids(whole.subList(3, 6)), ids(next.toList()));
        assertEquals(ids(whole.subList(0, 2)), ids(previous.toList()));
    }

    @Test
    void values() {
        List<Order> whole = qb.from(Order.class).orderBy(o -> desc(o.getPrice())).limit(100).toList();
        double price = whole.get(2).getPrice();
        long id = whole.get(2).getId();
        // @start region="keyset-values"
        // selected values have no row to read, so the place is given by values
        ValueQuery<OrderView> next = qb.from(Order.class)
                .orderBy(o -> desc(o.getPrice()))
                .select(o -> new OrderView(o.getId(), o.getPrice()))
                .afterKeys(price, id)
                .limit(3);
        assertEquals("select e0.id, e0.price from Order e0 where e0.price <= :p1 and (e0.price < :p1 or e0.id > :p2)"
                + " order by e0.price desc, e0.id asc", next.toHql().hql());
        // @end
        assertEquals(ids(whole.subList(3, 6)), next.toList().stream().map(OrderView::id).toList());
        assertEquals(ids(whole.subList(0, 2)), qb.from(Order.class).orderBy(o -> desc(o.getPrice()))
                .select(o -> new OrderView(o.getId(), o.getPrice())).beforeKeys(price, id).toList()
                .stream().map(OrderView::id).toList());
    }

    @Test
    void nullKeys() {
        List<Order> whole = qb.from(Order.class).orderBy(o -> asc(o.getDescription()).desc(o.getPrice())).limit(100).toList();
        Order nullDescription = whole.getFirst();
        // @start region="keyset-nulls"
        // NULL is a place in the order too: with asc, NULL comes first, so every value comes after it
        OrderedSelectQuery<Order> next = qb.from(Order.class)
                .orderBy(o -> asc(o.getDescription()).desc(o.getPrice()))
                .after(nullDescription)
                .limit(3);
        assertEquals("select e0 from Order e0 where e0.description is not null or (e0.description is null"
                + " and (e0.price < :p1 or (e0.price = :p1 and e0.id > :p2)))"
                + " order by e0.description asc nulls first, e0.price desc, e0.id asc", next.toHql().hql());
        // @end
        assertEquals(ids(whole.subList(1, 4)), ids(next.toList()));
    }

    @Test
    void everyOrderWalks() {
        walk(() -> qb.from(Order.class).orderBy(o -> asc(o.getPrice())));
        walk(() -> qb.from(Order.class).orderBy(o -> desc(o.getPrice())));
        walk(() -> qb.from(Order.class).orderBy(o -> asc(o.getDescription()).desc(o.getPrice())));
        walk(() -> qb.from(Order.class).orderBy(o -> asc(o.getDescription(), Nulls.LAST).asc(o.getPrice())));
        walk(() -> qb.from(Order.class).orderBy(o -> desc(o.getTotal())));
        walk(() -> qb.from(Order.class).orderBy(o -> desc(o.getTotal(), Nulls.FIRST)));
        walk(() -> qb.from(Order.class).orderBy(o -> asc(o.getCnt()).desc(o.getDescription())));
        walk(() -> qb.from(Order.class).orderBy(o -> desc(o.getCnt(), Nulls.LAST).asc(o.getTotal(), Nulls.LAST)));
    }

    @Test
    void associationKey() {
        // the customer of a row read outside a transaction is not loaded: the values are given with afterKeys
        List<Order> whole = qb.from(Order.class).orderBy(o -> asc(o.getCustomer().getName()).asc(o.getPrice())).limit(100).toList();
        Order withCustomer = whole.getLast();
        assertEquals("LQL-4051", code(assertThrows(IllegalArgumentException.class, () -> qb.from(Order.class)
                .orderBy(o -> asc(o.getCustomer().getName()).asc(o.getPrice())).after(withCustomer).toHql()).getMessage()));
        java.util.Map<Long, String> names = new java.util.HashMap<>();
        EntityManager em = emf.createEntityManager();
        try {
            for (Order o : em.createQuery("select o from Order o left join fetch o.customer", Order.class).getResultList()) {
                names.put(o.getId(), o.getCustomer() == null ? null : o.getCustomer().getName());
            }
        } finally {
            em.close();
        }
        List<Long> forward = new ArrayList<>();
        List<Order> page = qb.from(Order.class).orderBy(o -> asc(o.getCustomer().getName()).asc(o.getPrice())).limit(2).toList();
        while (!page.isEmpty()) {
            forward.addAll(ids(page));
            Order last = page.getLast();
            page = qb.from(Order.class).orderBy(o -> asc(o.getCustomer().getName()).asc(o.getPrice()))
                    .afterKeys(names.get(last.getId()), last.getPrice(), last.getId()).limit(2).toList();
        }
        assertEquals(ids(whole), forward);
    }

    @Test
    void withOtherConditions() {
        // the keyset condition is joined with "and"; a condition with "or" outside brackets gets brackets
        List<Order> whole = qb.from(Order.class).where(o -> o.getCnt() == null || o.getCnt() > 1)
                .orderBy(o -> asc(o.getPrice())).limit(100).toList();
        OrderedSelectQuery<Order> next = qb.from(Order.class).where(o -> o.getCnt() == null || o.getCnt() > 1)
                .orderBy(o -> asc(o.getPrice())).after(whole.get(1)).limit(100);
        assertEquals("select e0 from Order e0 where (e0.cnt is null or e0.cnt > 1)"
                + " and e0.price >= :p1 and (e0.price > :p1 or e0.id > :p2) order by e0.price asc, e0.id asc",
                next.toHql().hql());
        assertEquals(ids(whole.subList(2, whole.size())), ids(next.toList()));
    }

    @Test
    void inDerivedTable() {
        List<Order> whole = qb.from(Order.class).orderBy(o -> asc(o.getPrice())).limit(100).toList();
        double price = whole.get(2).getPrice();
        long id = whole.get(2).getId();
        // after works in the query of a derived table; before would need the rows backwards there
        DerivedQuery<OrderView> after = qb.from(qb.from(Order.class).orderBy(o -> asc(o.getPrice()))
                .select(o -> new OrderView(o.getId(), o.getPrice())).afterKeys(price, id).limit(3));
        assertEquals(ids(whole.subList(3, 6)).stream().sorted().toList(),
                after.toList().stream().map(OrderView::id).sorted().toList());
        assertEquals("LQL-4052", code(assertThrows(IllegalStateException.class, () -> qb.from(qb.from(Order.class)
                .orderBy(o -> asc(o.getPrice())).select(o -> new OrderView(o.getId(), o.getPrice()))
                .beforeKeys(price, id).limit(3)).toHql()).getMessage()));
    }

    @Test
    void refused() {
        // no order: there is no next row
        assertEquals("LQL-4049", code(assertThrows(IllegalStateException.class,
                () -> qb.from(Order.class).limit(3).after(new Order())).getMessage()));
        // a key value for each key, and the id last
        assertEquals("LQL-4050", code(assertThrows(IllegalArgumentException.class,
                () -> qb.from(Order.class).orderBy(o -> asc(o.getPrice())).afterKeys(10.0).toHql()).getMessage()));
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
