package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lambdaql.Agg;
import org.lambdaql.Win;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.lambdaql.query.By.asc;
import static org.lambdaql.query.By.desc;

/**
 * Window functions (ROADMAP D96): {@code Win.partitionBy(k).orderBy(desc(x)).rank()} is
 * {@code rank() over (partition by k order by x desc)}. Each test checks the HQL and compares the rows with the same
 * calculation in Java.
 */
@SpringBootTest(classes = WindowFunctionTest.Context.class)
@ActiveProfiles("test")
class WindowFunctionTest {

    /** An order with its places in the customer's orders. */
    record Ranked(Long id, Integer customerId, double price, long rank, long dense) {
    }

    /** An order with a running number. */
    record Numbered(Long id, long no) {
    }

    /** An order with the total up to it. */
    record Running(Long id, Double total) {
    }

    /** An order next to the values of all orders. */
    record Share(Long id, long cnt, Double total, Double average, Double lowest, Double highest) {
    }

    @Autowired
    private EntityManagerFactory emf;

    private QueryBuilder qb;
    private final List<Order> orders = new ArrayList<>();

    @BeforeEach
    void seed() {
        qb = new QueryBuilder(emf);
        orders.clear();
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            for (String e : List.of("Item", "Order", "Customer")) em.createQuery("delete from " + e).executeUpdate();
            Customer kim = new Customer(1, "Kim", null), lee = new Customer(2, "Lee", null);
            em.persist(kim);
            em.persist(lee);
            Object[][] rows = {{50.0, kim, 2}, {150.0, kim, null}, {150.0, kim, 1}, {20.0, kim, 7}, {250.0, lee, 3}, {120.0, null, 4}};
            for (Object[] r : rows) {
                Order o = new Order();
                o.setStatus((short) 1);
                o.setPrice((Double) r[0]);
                o.setCustomer((Customer) r[1]);
                o.setCnt((Integer) r[2]);
                em.persist(o);
                orders.add(o);
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    private static Integer customerId(Order o) {
        return o.getCustomer() == null ? null : o.getCustomer().getId();
    }

    @Test
    void rank() {
        // @start region="rank"
        // the place of each order among the orders of its customer
        ValueQuery<Ranked> q = qb.from(Order.class)
                .orderBy(o -> asc(o.getId()))
                .select(o -> new Ranked(o.getId(), o.getCustomer().getId(), o.getPrice(),
                        Win.partitionBy(o.getCustomer().getId()).orderBy(desc(o.getPrice())).rank(),
                        Win.partitionBy(o.getCustomer().getId()).orderBy(desc(o.getPrice())).denseRank()));
        assertEquals("select e0.id, e0.customer.id, e0.price,"
                + " rank() over (partition by e0.customer.id order by e0.price desc),"
                + " dense_rank() over (partition by e0.customer.id order by e0.price desc)"
                + " from Order e0 order by e0.id asc", q.toHql().hql());
        // @end
        List<Ranked> want = orders.stream().map(o -> {
            List<Double> higher = orders.stream().filter(x -> Objects.equals(customerId(x), customerId(o)) && x.getPrice() > o.getPrice()).map(Order::getPrice).toList();
            return new Ranked(o.getId(), customerId(o), o.getPrice(), higher.size() + 1, higher.stream().distinct().count() + 1);
        }).toList();
        assertEquals(want, q.toList());
    }

    @Test
    void rowNumber() {
        // @start region="row-number"
        // no partition: one number over all orders. The id makes the order of equal prices fixed
        ValueQuery<Numbered> q = qb.from(Order.class)
                .orderBy(o -> asc(o.getId()))
                .select(o -> new Numbered(o.getId(), Win.orderBy(desc(o.getPrice()).asc(o.getId())).rowNumber()));
        assertEquals("select e0.id, row_number() over (order by e0.price desc, e0.id asc) from Order e0 order by e0.id asc", q.toHql().hql());
        // @end
        List<Order> sorted = orders.stream().sorted(Comparator.comparing(Order::getPrice).reversed().thenComparing(Order::getId)).toList();
        assertEquals(orders.stream().map(o -> new Numbered(o.getId(), sorted.indexOf(o) + 1)).toList(), q.toList());
    }

    @Test
    void running() {
        // @start region="running"
        // a running total: with an order, the sum ends at the row itself
        ValueQuery<Running> q = qb.from(Order.class)
                .orderBy(o -> asc(o.getId()))
                .select(o -> new Running(o.getId(), Win.partitionBy(o.getCustomer().getId()).orderBy(asc(o.getId())).sum(o.getPrice())));
        assertEquals("select e0.id, sum(e0.price) over (partition by e0.customer.id order by e0.id asc) from Order e0 order by e0.id asc", q.toHql().hql());
        // @end
        assertEquals(orders.stream().map(o -> new Running(o.getId(), orders.stream()
                .filter(x -> Objects.equals(customerId(x), customerId(o)) && x.getId() <= o.getId()).mapToDouble(Order::getPrice).sum())).toList(), q.toList());
    }

    @Test
    void share() {
        // @start region="share"
        // Win.all(): the values of all rows next to each row
        ValueQuery<Share> q = qb.from(Order.class)
                .orderBy(o -> asc(o.getId()))
                .select(o -> new Share(o.getId(), Win.all().count(), Win.all().sum(o.getPrice()), Win.all().avg(o.getPrice()),
                        Win.all().min(o.getPrice()), Win.all().max(o.getPrice())));
        assertEquals("select e0.id, count(*) over (), sum(e0.price) over (), avg(e0.price) over (), min(e0.price) over (),"
                + " max(e0.price) over () from Order e0 order by e0.id asc", q.toHql().hql());
        // @end
        double total = orders.stream().mapToDouble(Order::getPrice).sum();
        List<Share> rows = q.toList();
        assertEquals(6, rows.size());
        for (Share s : rows) {
            assertEquals(6, s.cnt());
            assertEquals(total, s.total(), 0.001);
            assertEquals(total / 6, s.average(), 0.01);
            assertEquals(20.0, s.lowest());
            assertEquals(250.0, s.highest());
        }
    }

    @Test
    void topOfEachGroup() {
        // @start region="top-n"
        // the two highest orders of each customer: number the rows, then query those rows
        ValueQuery<Ranked> rows = qb.from(Order.class)
                .where(o -> o.getCustomer() != null)
                .select(o -> new Ranked(o.getId(), o.getCustomer().getId(), o.getPrice(),
                        Win.partitionBy(o.getCustomer().getId()).orderBy(desc(o.getPrice()).asc(o.getId())).rowNumber(), 0));
        DerivedQuery<Ranked> top = qb.from(rows).where(r -> r.rank() <= 2);
        // @end
        List<Long> want = orders.stream().filter(o -> o.getCustomer() != null && orders.stream()
                .filter(x -> Objects.equals(customerId(x), customerId(o))
                        && (x.getPrice() > o.getPrice() || x.getPrice() == o.getPrice() && x.getId() < o.getId())).count() < 2)
                .map(Order::getId).toList();
        assertEquals(want, top.toList().stream().map(Ranked::id).sorted().toList());
    }

    @Test
    void valuesInTheWindow() {
        // a nullable order key keeps the NULL position of orderBy, and a captured value is a parameter
        double rate = 2;
        ValueQuery<Running> q = qb.from(Order.class).orderBy(o -> asc(o.getId()))
                .select(o -> new Running(o.getId(), Win.orderBy(asc(o.getCnt()).asc(o.getId())).sum(o.getPrice() * rate)));
        assertEquals("select e0.id, sum((e0.price * :p1)) over (order by e0.cnt asc nulls first, e0.id asc) from Order e0 order by e0.id asc", q.toHql().hql());
        Comparator<Order> byCnt = Comparator.comparing(Order::getCnt, Comparator.nullsFirst(Comparator.naturalOrder()));
        assertEquals(orders.stream().map(o -> new Running(o.getId(), orders.stream().filter(x -> byCnt.compare(x, o) <= 0)
                .mapToDouble(x -> x.getPrice() * rate).sum())).toList(), q.toList());
        // a path past an association is a left join: orders without a customer stay
        ValueQuery<Long> names = qb.from(Order.class).select(o -> Win.partitionBy(o.getCustomer().getName()).count());
        assertEquals("select count(*) over (partition by j1.name) from Order e0 left join e0.customer j1", names.toHql().hql());
        assertEquals(List.of(1L, 1L, 4L, 4L, 4L, 4L), names.toList().stream().sorted().toList());
        // the NULL cnt is not counted; two partition keys; part of a calculation
        assertEquals(5L, qb.from(Order.class).select(o -> Win.all().count(o.getCnt())).limit(1).first().orElseThrow());
        assertEquals(6, qb.from(Order.class).select(o -> Win.partitionBy(o.getStatus(), o.getId()).count()).toList().size());
        assertEquals(740.0, qb.from(Order.class).select(o -> o.getPrice() / Win.all().sum(o.getPrice())).toList().stream().mapToDouble(d -> d * 740).sum(), 0.01);
        // the sum of a whole-number column
        assertEquals(List.of(17, 17, 17, 17, 17, 17), qb.from(Order.class).select(o -> Win.all().sum(o.getCnt())).toList());
        Integer sum = qb.from(Order.class).select(o -> Agg.sum(o.getCnt())).one().orElseThrow();        // the type is the one of the lambda
        assertEquals(17, sum);
        // joined entities
        ValueQuery<Long> joined = qb.from(Order.class).join(Customer.class, (o, c) -> o.getCustomer() == c)
                .select((o, c) -> Win.partitionBy(c.getName()).orderBy(desc(o.getPrice()).asc(o.getId())).rowNumber());
        assertEquals(List.of(1L, 1L, 2L, 3L, 4L), joined.toList().stream().sorted().toList());
    }

    /** A row whose component names are words that some databases reserve. */
    record Words(Long key, long rank, Integer year, Short order, Double value, Integer user, Long rows, Integer level) {
    }

    @Test
    void reservedNames() {
        ValueQuery<Words> words = qb.from(Order.class).where(o -> o.getCnt() == 7)
                .select(o -> new Words(o.getId(), Win.orderBy(asc(o.getId())).rank(), o.getCnt(), o.getStatus(), o.getPrice(), o.getCnt(), o.getId(), o.getCnt()));
        DerivedQuery<Words> q = qb.from(words).where(w -> w.rank() == 1 && w.year() == 7 && w.order() == 1 && w.value() > 1);
        Long id = orders.stream().filter(o -> Objects.equals(o.getCnt(), 7)).findFirst().orElseThrow().getId();
        assertEquals(List.of(new Words(id, 1, 7, (short) 1, 20.0, 7, id, 7)), q.toList());
        Cte<Words> cte = qb.with(words);
        assertEquals(List.of(id), qb.from(Order.class).join(cte, (o, w) -> w.key().equals(o.getId()) && w.rank() == 1)
                .orderBy((o, w) -> desc(w.level())).select((o, w) -> w.key()).toList());
    }

    /** The rows of one customer. */
    record Total(Integer customerId, Double total) {
    }

    /** The place of a customer. */
    record Place(Integer customerId, long rank) {
    }

    @Test
    void afterGrouping() {
        // @start region="after-group"
        // rank the grouped rows: group first, then use Win on the result
        ValueQuery<Total> totals = qb.from(Order.class)
                .where(o -> o.getCustomer() != null)
                .groupBy(o -> o.getCustomer().getId())
                .select(o -> new Total(o.getCustomer().getId(), Agg.sum(o.getPrice())));
        ValueQuery<Place> places = qb.from(totals)
                .select(t -> new Place(t.customerId(), Win.orderBy(desc(t.total())).rank()));
        // @end
        assertEquals(List.of(new Place(1, 1), new Place(2, 2)), places.toList().stream().sorted(Comparator.comparing(Place::customerId)).toList());
    }

    private static void refused(String code, org.junit.jupiter.api.function.Executable q) {
        assertEquals(code, assertThrows(LambdaQLException.class, q).code());
    }

    @Test
    void refusedPlaces() {
        // @start region="rules"
        // a window function is a select value only
        assertEquals("LQL-3080", assertThrows(LambdaQLException.class,
                () -> qb.from(Order.class).where(o -> Win.orderBy(desc(o.getPrice())).rank() <= 3)).code());
        // not together with groupBy or Agg
        assertEquals("LQL-3081", assertThrows(LambdaQLException.class,
                () -> qb.from(Order.class).select(o -> new Numbered(Agg.count(), Win.all().count())).toHql()).code());
        // @end
        refused("LQL-3080", () -> qb.from(Order.class).orderBy(o -> desc(Win.orderBy(desc(o.getPrice())).rank())).toHql());
        refused("LQL-3080", () -> qb.from(Order.class).groupBy(o -> Win.orderBy(desc(o.getPrice())).rank()));
        refused("LQL-3080", () -> qb.from(Order.class).groupBy(o -> o.getStatus()).having(o -> Win.all().count() > 1));
        refused("LQL-3080", () -> qb.from(Order.class).select(o -> Win.orderBy(desc(Win.all().sum(o.getPrice()))).rank()).toHql());
        refused("LQL-3080", () -> qb.update(Order.class).set(o -> o.setPrice(Win.all().sum(o.getPrice()))).all().toHql());
        refused("LQL-3081", () -> qb.from(Order.class).groupBy(o -> o.getStatus()).select(o -> new Numbered((long) o.getStatus(), Win.all().count())).toHql());
        refused("LQL-3081", () -> qb.from(Order.class).select(o -> Win.orderBy(desc(Agg.sum(o.getPrice()))).rank()).toHql());
        refused("LQL-3034", () -> qb.from(Order.class).select(o -> Win.partitionBy("a").count()).toHql());
        assertThrows(IllegalStateException.class, () -> Win.partitionBy(1));
        assertThrows(IllegalStateException.class, () -> Win.orderBy(null));
        assertThrows(IllegalStateException.class, Win::all);
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
