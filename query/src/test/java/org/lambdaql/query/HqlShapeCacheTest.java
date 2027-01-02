package org.lambdaql.query;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lambdaql.Agg;
import org.lambdaql.Win;
import org.lambdaql.engine.render.HqlRenderer;
import org.lambdaql.engine.render.ShapeKey;
import org.lambdaql.exception.LambdaQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lambdaql.query.By.asc;
import static org.lambdaql.query.By.sort;

/**
 * The HQL shape cache: a query with the same shape and other captured values reuses the HQL text of an earlier call and
 * binds only the new values. Every case checks that the result is the same as rendering without the cache: the HQL,
 * the parameters, the errors, the log messages and the side effects of the captured values.
 *
 * <p>Each test uses its own lambdas, so the counters of one test do not depend on the tests that ran before it.
 * The region markers are used by Javadoc snippet tags.
 */
@SpringBootTest(classes = HqlShapeCacheTest.Context.class)
@ActiveProfiles("test")
class HqlShapeCacheTest {

    @Autowired
    private EntityManagerFactory emf;

    private QueryBuilder qb;
    private List<Order> orders;

    /** One row of a grouped select: the customer id, the number of orders and their total price. */
    record Stat(Integer customerId, long count, Double total) {
    }

    @BeforeEach
    void seed() {
        qb = new QueryBuilder(emf);
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            for (String e : List.of("Item", "Order", "Customer", "Ledger")) em.createQuery("delete from " + e).executeUpdate();
            Customer kim = new Customer(1, "Kim", null);
            kim.setGrade(5);
            Customer lee = new Customer(2, "Lee", null);
            lee.setGrade(2);
            em.persist(kim);
            em.persist(lee);
            Object[][] rows = {
                    // price, status, description, cnt, total, customer
                    {50.0, 1, "a", 1, 10.0, kim},
                    {150.0, 1, "b", 2, null, kim},
                    {250.0, 2, null, 3, 100.0, lee},
                    {120.0, 1, "O'Brien", 4, 100.0, null},
                    {80.0, 3, "50%_x", 5, null, lee},
            };
            List<Order> made = new ArrayList<>();
            for (Object[] r : rows) {
                Order o = new Order();
                o.setPrice((Double) r[0]);
                o.setStatus(((Integer) r[1]).shortValue());
                o.setActive(true);
                o.setDescription((String) r[2]);
                o.setCnt((Integer) r[3]);
                o.setTotal((Double) r[4]);
                o.setCustomer((Customer) r[5]);
                em.persist(o);
                made.add(o);
            }
            int[] qty = {5, 20, 15, 1, 12};
            for (int k = 0; k < qty.length; k++) {
                Item i = new Item();
                i.setOrder(made.get(k));
                i.setQty(qty[k]);
                i.setPrice(1.0);
                em.persist(i);
            }
            em.getTransaction().commit();
            orders = em.createQuery("select o from Order o left join fetch o.customer", Order.class).getResultList();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
        for (String[] row : new String[][]{{"1", "10.50"}, {"2", "20.00"}, {"3", "30.25"}}) {
            long id = Long.parseLong(row[0]);
            BigDecimal amount = new BigDecimal(row[1]);
            qb.insert(Ledger.class).values(l -> {
                l.setId(id);
                l.setAmount(amount);
                l.setCnt((int) id);
            }).execute();
        }
    }

    private static long hits() {
        return QueryContext.SHAPE_HITS.sum();
    }

    private static long misses() {
        return QueryContext.SHAPE_MISSES.sum();
    }

    private static List<Long> ids(List<Order> list) {
        return list.stream().map(Order::getId).sorted().toList();
    }

    /** Checks that the cached render gives the same HQL and parameters as a render without the cache. */
    private static void sameAsWithoutCache(RenderedQuery cached, RenderedQuery plain) {
        assertEquals(plain.hql(), cached.hql());
        assertEquals(plain.parameters(), cached.parameters());
        assertEquals(new ArrayList<>(plain.parameters().keySet()), new ArrayList<>(cached.parameters().keySet()));
    }

    private static Map<String, Object> nullParam() {
        return Collections.singletonMap("p1", null);
    }

    // ------------------------------------------------------------------ hits

    private SelectQuery<Order> byPrice(Double min) {
        return qb.from(Order.class).where(o -> o.getPrice() > min);
    }

    @Test
    void secondCallHits() {
        // @start region="shape-cache"
        long hits = QueryContext.SHAPE_HITS.sum();
        RenderedQuery a = byPrice(100.0).toHql();           // the first call renders and keeps the text
        RenderedQuery b = byPrice(200.0).toHql();           // the same shape: the text is reused, 200.0 is bound
        assertEquals("select e0 from Order e0 where e0.price > :p1", b.hql());
        assertSame(a.hql(), b.hql());                       // the same String instance
        assertEquals(Map.of("p1", 200.0), b.parameters());
        assertEquals(hits + 1, QueryContext.SHAPE_HITS.sum());
        // @end
        assertEquals(Map.of("p1", 100.0), a.parameters());
        assertEquals(ids(orders.stream().filter(o -> o.getPrice() > 200.0).toList()), ids(byPrice(200.0).toList()));
    }

    private SelectQuery<Order> byTotal(Double v) {
        return qb.from(Order.class).where(o -> Objects.equals(o.getTotal(), v));
    }

    @Test
    void nullThenValueThenNull() {
        ch.qos.logback.classic.Logger log = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(HqlRenderer.class);
        ListAppender<ILoggingEvent> seen = new ListAppender<>();
        seen.start();
        log.addAppender(seen);
        try {
            Supplier<Long> warns = () -> seen.list.stream()
                    .filter(e -> e.getLevel() == Level.WARN && e.getFormattedMessage().startsWith("[LQL-4045]")).count();
            RenderedQuery first = byTotal(null).toHql();
            assertEquals("select e0 from Order e0 where e0.total = :p1", first.hql());
            assertEquals(nullParam(), first.parameters());
            assertEquals(1L, warns.get());

            RenderedQuery value = byTotal(100.0).toHql();
            assertEquals("select e0 from Order e0 where e0.total = :p1", value.hql());
            assertEquals(Map.of("p1", 100.0), value.parameters());
            assertEquals(1L, warns.get());

            long hits = hits();
            RenderedQuery again = byTotal(null).toHql();
            assertEquals(hits + 1, hits());
            assertEquals(nullParam(), again.parameters());
            assertEquals(2L, warns.get());                  // the hit logs the same WARN
            List<String> texts = seen.list.stream()
                    .filter(e -> e.getLevel() == Level.WARN && e.getFormattedMessage().startsWith("[LQL-4045]"))
                    .map(ILoggingEvent::getFormattedMessage).toList();
            assertEquals(texts.get(0), texts.get(1));
            assertEquals(List.of(), byTotal(null).toList());
        } finally {
            log.detachAppender(seen);
        }
    }

    private SelectQuery<Order> statusAtLeast(double v) {
        return qb.from(Order.class).where(o -> o.getStatus() >= v);
    }

    @Test
    void wholeNumberVariants() {
        for (double v : new double[]{2, 2.5, 1e20, -1e20, 2.5, 2, 1e20}) {
            sameAsWithoutCache(statusAtLeast(v).toHql(), statusAtLeast(v).toHqlWithoutCache());
        }
        long hits = hits();
        RenderedQuery rounded = statusAtLeast(2.5).toHql();
        assertEquals(hits + 1, hits());
        assertEquals("select e0 from Order e0 where e0.status >= :p1", rounded.hql());
        assertEquals(Map.of("p1", (short) 3), rounded.parameters());
        assertEquals(ids(orders.stream().filter(o -> o.getStatus() >= 2.5).toList()), ids(statusAtLeast(2.5).toList()));
    }

    private OrderedSelectQuery<Order> byDirection(Direction dir) {
        return qb.from(Order.class).orderBy(o -> sort(o.getPrice(), dir));
    }

    @Test
    void runtimeDirection() {
        assertEquals("select e0 from Order e0 order by e0.price asc", byDirection(Direction.ASC).toHql().hql());
        assertEquals("select e0 from Order e0 order by e0.price desc", byDirection(Direction.DESC).toHql().hql());
        long hits = hits();
        RenderedQuery asc = byDirection(Direction.ASC).toHql();
        assertEquals(hits + 1, hits());
        sameAsWithoutCache(asc, byDirection(Direction.ASC).toHqlWithoutCache());
        List<Long> sorted = orders.stream().sorted(Comparator.comparingDouble(Order::getPrice).reversed()).map(Order::getId).toList();
        assertEquals(sorted, byDirection(Direction.DESC).toList().stream().map(Order::getId).toList());
        // a null direction throws the same error with and without the cache, on every call
        String plain = assertThrows(LambdaQLException.class, () -> byDirection(null).toHqlWithoutCache()).code();
        assertEquals("LQL-4004", plain);
        assertEquals(plain, assertThrows(LambdaQLException.class, () -> byDirection(null).toHql()).code());
        assertEquals(plain, assertThrows(LambdaQLException.class, () -> byDirection(null).toHql()).code());
    }

    private OrderedSelectQuery<Order> pricierSortedBy(Double min, SortSpec<Order> spec) {
        return qb.from(Order.class).where(o -> o.getPrice() > min).orderBy(spec);
    }

    @Test
    void outsideSortHits() {
        // an outside sort (a property name, as a Spring Sort gives it) keeps its keys, so the query is cached
        SortSpec<Order> byName = SortSpec.ofPath(Order.class, "customer.name", Direction.DESC);
        RenderedQuery first = pricierSortedBy(0.0, byName).toHql();
        long hits = hits();
        RenderedQuery again = pricierSortedBy(100.0, SortSpec.ofPath(Order.class, "customer.name", Direction.DESC)).toHql();
        assertEquals(hits + 1, hits());
        assertSame(first.hql(), again.hql());
        assertEquals(Map.of("p1", 100.0), again.parameters());
        sameAsWithoutCache(again, pricierSortedBy(100.0, byName).toHqlWithoutCache());
        // another direction, another path, or the reversed sort is another shape with its own text
        RenderedQuery asc = pricierSortedBy(100.0, SortSpec.ofPath(Order.class, "customer.name", Direction.ASC)).toHql();
        sameAsWithoutCache(asc, pricierSortedBy(100.0, SortSpec.ofPath(Order.class, "customer.name", Direction.ASC)).toHqlWithoutCache());
        RenderedQuery reversed = pricierSortedBy(100.0, byName.reversed()).toHql();
        sameAsWithoutCache(reversed, pricierSortedBy(100.0, byName.reversed()).toHqlWithoutCache());
        assertFalse(asc.hql().equals(again.hql()));
        assertFalse(reversed.hql().equals(again.hql()));
        // the rows follow the sort on every call
        SortSpec<Order> byPrice = SortSpec.ofPath(Order.class, "price", Direction.DESC);
        List<Long> sorted = orders.stream().filter(o -> o.getPrice() > 100.0)
                .sorted(Comparator.comparingDouble(Order::getPrice).reversed()).map(Order::getId).toList();
        assertEquals(sorted, pricierSortedBy(100.0, byPrice).toList().stream().map(Order::getId).toList());
        hits = hits();
        assertEquals(sorted, pricierSortedBy(100.0, SortSpec.ofPath(Order.class, "price", Direction.DESC)).toList().stream().map(Order::getId).toList());
        assertEquals(hits + 1, hits());
    }

    @Test
    void outsideSortOfSeveralKeysHits() {
        // Sort.by("customer.name").descending().and(Sort.by("price")) gives two outside keys; a lambda key may follow
        Supplier<SortSpec<Order>> twoPaths = () -> SortSpec.ofPath(Order.class, "customer.name", Direction.DESC)
                .then(SortSpec.ofPath(Order.class, "price", Direction.ASC));
        Supplier<SortSpec<Order>> pathThenLambda = () -> SortSpec.ofPath(Order.class, "customer.name", Direction.ASC)
                .then(o -> asc(o.getId()));
        for (Supplier<SortSpec<Order>> spec : List.of(twoPaths, pathThenLambda)) {
            RenderedQuery first = pricierSortedBy(0.0, spec.get()).toHql();
            long hits = hits();
            RenderedQuery again = pricierSortedBy(100.0, spec.get()).toHql();
            assertEquals(hits + 1, hits());
            assertSame(first.hql(), again.hql());
            sameAsWithoutCache(again, pricierSortedBy(100.0, spec.get()).toHqlWithoutCache());
            assertEquals(ids(orders.stream().filter(o -> o.getPrice() > 100.0).toList()),
                    ids(pricierSortedBy(100.0, spec.get()).toList()));
        }
        RenderedQuery two = pricierSortedBy(1.0, twoPaths.get()).toHql();
        assertTrue(two.hql().endsWith("order by j1.name desc nulls last, e0.price asc"), two.hql());
    }

    private OrderedSelectQuery<Order> byPriceIn(Direction dir) {
        return qb.from(Order.class).orderBy(o -> o.getPrice(), dir);
    }

    @Test
    void keyWithDirectionHits() {
        assertEquals("select e0 from Order e0 order by e0.price desc", byPriceIn(Direction.DESC).toHql().hql());
        assertEquals("select e0 from Order e0 order by e0.price asc", byPriceIn(Direction.ASC).toHql().hql());
        long hits = hits();
        RenderedQuery desc = byPriceIn(Direction.DESC).toHql();
        RenderedQuery asc = byPriceIn(Direction.ASC).toHql();
        assertEquals(hits + 2, hits());
        sameAsWithoutCache(desc, byPriceIn(Direction.DESC).toHqlWithoutCache());
        sameAsWithoutCache(asc, byPriceIn(Direction.ASC).toHqlWithoutCache());
        List<Long> sorted = orders.stream().sorted(Comparator.comparingDouble(Order::getPrice)).map(Order::getId).toList();
        assertEquals(sorted, byPriceIn(Direction.ASC).toList().stream().map(Order::getId).toList());
    }

    /** The row number of an order in the price order of a run-time direction. */
    record Numbered(Long id, long no) {
    }

    private ValueQuery<Numbered> numberedBy(Direction dir) {
        return qb.from(Order.class)
                .orderBy(o -> asc(o.getId()))
                .select(o -> new Numbered(o.getId(), Win.orderBy(sort(o.getPrice(), dir).asc(o.getId())).rowNumber()));
    }

    @Test
    void windowRuntimeDirection() {
        // the direction inside the window is read on every call: ASC and DESC get their own templates
        for (Direction dir : List.of(Direction.ASC, Direction.DESC)) {
            sameAsWithoutCache(numberedBy(dir).toHql(), numberedBy(dir).toHqlWithoutCache());
        }
        assertEquals("select e0.id, row_number() over (order by e0.price desc, e0.id asc) from Order e0 order by e0.id asc",
                numberedBy(Direction.DESC).toHqlWithoutCache().hql());
        long hits = hits();
        RenderedQuery asc = numberedBy(Direction.ASC).toHql();
        RenderedQuery desc = numberedBy(Direction.DESC).toHql();
        assertEquals(hits + 2, hits());
        assertEquals("select e0.id, row_number() over (order by e0.price asc, e0.id asc) from Order e0 order by e0.id asc", asc.hql());
        sameAsWithoutCache(asc, numberedBy(Direction.ASC).toHqlWithoutCache());
        sameAsWithoutCache(desc, numberedBy(Direction.DESC).toHqlWithoutCache());
        // the rows of a hit are the rows of the query the text stands for
        for (Direction dir : List.of(Direction.ASC, Direction.DESC, Direction.ASC)) {
            Comparator<Order> byPrice = Comparator.comparingDouble(Order::getPrice);
            List<Order> sorted = orders.stream().sorted((dir == Direction.ASC ? byPrice : byPrice.reversed())
                    .thenComparing(Order::getId)).toList();
            List<Numbered> expected = orders.stream().sorted(Comparator.comparing(Order::getId))
                    .map(o -> new Numbered(o.getId(), sorted.indexOf(o) + 1)).toList();
            assertEquals(expected, numberedBy(dir).toList());
        }
        assertEquals("LQL-4004", assertThrows(LambdaQLException.class, () -> numberedBy(null).toHql()).code());
    }

    /** A holder of a limit, read with a method call inside the lambda. */
    record Limit(double value) {
    }

    private SelectQuery<Order> pricierThan(Limit limit) {
        return qb.from(Order.class).where(o -> o.getPrice() > limit.value());
    }

    @Test
    void capturedValueFailsOnHit() {
        // the first call keeps a template; a later call whose captured value cannot be computed fails in the replay
        // with the same error as a rendering without the cache (verify mode renders it too and compares)
        assertEquals("select e0 from Order e0 where e0.price > :p1", pricierThan(new Limit(100)).toHql().hql());
        RuntimeException plain = assertThrows(RuntimeException.class, () -> pricierThan(null).toHqlWithoutCache());
        RuntimeException cached = assertThrows(RuntimeException.class, () -> pricierThan(null).toHql());
        assertEquals(plain.getClass(), cached.getClass());
        assertEquals(plain.getMessage(), cached.getMessage());
        long hits = hits();
        assertEquals(Map.of("p1", 200.0), pricierThan(new Limit(200)).toHql().parameters());
        assertEquals(hits + 1, hits());
    }

    private SelectQuery<Order> cntIn(List<Integer> list) {
        return qb.from(Order.class).where(o -> list.contains(o.getCnt()));
    }

    @Test
    void inLists() {
        RenderedQuery two = cntIn(List.of(1, 2)).toHql();
        assertEquals("select e0 from Order e0 where e0.cnt in (:p1)", two.hql());
        assertEquals(Map.of("p1", List.of(1, 2)), two.parameters());
        sameAsWithoutCache(cntIn(List.of()).toHql(), cntIn(List.of()).toHqlWithoutCache());
        long hits = hits();
        RenderedQuery one = cntIn(List.of(1)).toHql();
        assertEquals(hits + 1, hits());
        assertEquals(Map.of("p1", List.of(1)), one.parameters());
        assertEquals(ids(orders.stream().filter(o -> o.getCnt() == 1).toList()), ids(cntIn(List.of(1)).toList()));
        assertEquals("LQL-4007", assertThrows(LambdaQLException.class, () -> cntIn(null).toHql()).code());
        assertEquals("LQL-4008", assertThrows(LambdaQLException.class, () -> cntIn(Arrays.asList((Integer) null)).toHql()).code());
        assertEquals("LQL-4007", assertThrows(LambdaQLException.class, () -> cntIn(null).toHql()).code());
    }

    private SelectQuery<Order> prefix(String p) {
        return qb.from(Order.class).where(o -> o.getDescription().startsWith(p));
    }

    @Test
    void likePattern() {
        assertEquals(Map.of("p1", "a%"), prefix("a").toHql().parameters());
        long hits = hits();
        RenderedQuery quoted = prefix("O'B").toHql();
        RenderedQuery escaped = prefix("50%_x").toHql();
        assertEquals(hits + 2, hits());
        assertEquals("select e0 from Order e0 where e0.description like :p1 escape '!'", escaped.hql());
        assertEquals(Map.of("p1", "O'B%"), quoted.parameters());
        assertEquals(Map.of("p1", "50!%!_x%"), escaped.parameters());
        sameAsWithoutCache(escaped, prefix("50%_x").toHqlWithoutCache());
        assertEquals(1, prefix("50%_x").toList().size());
    }

    private ValueQuery<BigDecimal> scaled(BigDecimal rate) {
        return qb.from(Ledger.class).where(l -> l.getId() == 3).select(l -> l.getAmount().multiply(rate));
    }

    @Test
    void bigDecimalOutOfRangeNotCached() {
        RenderedQuery first = scaled(new BigDecimal("1.5")).toHql();
        assertEquals("select (e0.amount * cast(:p1 as BigDecimal(38,10))) from Ledger e0 where e0.id = 3L", first.hql());
        long hits = hits();
        RenderedQuery second = scaled(new BigDecimal("2")).toHql();
        assertEquals(hits + 1, hits());
        assertEquals(Map.of("p1", new BigDecimal("2")), second.parameters());
        // 11 decimals do not fit BigDecimal(38,10): a literal, so this call is not kept
        BigDecimal fine = new BigDecimal("1.00000000001");
        RenderedQuery literal = scaled(fine).toHql();
        assertEquals(hits + 1, hits());
        assertTrue(literal.hql().contains("1.00000000001BD"), literal.hql());
        sameAsWithoutCache(literal, scaled(fine).toHqlWithoutCache());
        scaled(fine).toHql();
        assertEquals(hits + 1, hits());
        assertEquals(0, new BigDecimal("60.50").compareTo(scaled(new BigDecimal("2")).one().orElseThrow()));
    }

    private SelectQuery<Order> guardLast(Double min) {
        return qb.from(Order.class).where(o -> o.getPrice() > min || min == null);
    }

    @Test
    void foldChanges() {
        RenderedQuery none = guardLast(null).toHql();
        assertEquals("select e0 from Order e0", none.hql());
        assertEquals(Map.of(), none.parameters());
        RenderedQuery value = guardLast(100.0).toHql();
        assertEquals("select e0 from Order e0 where e0.price > :p1", value.hql());
        assertEquals(Map.of("p1", 100.0), value.parameters());
        long hits = hits();
        RenderedQuery again = guardLast(null).toHql();
        assertEquals(hits + 1, hits());
        // the check of "o.getPrice() > min" bound a parameter and removed it again: the hit has no parameter either
        assertEquals(Map.of(), again.parameters());
        sameAsWithoutCache(again, guardLast(null).toHqlWithoutCache());
        assertEquals(orders.size(), guardLast(null).toList().size());
    }

    private SelectQuery<Order> nextCntNamed(AtomicInteger n, String name) {
        return qb.from(Order.class).where(o -> o.getCnt() == n.incrementAndGet() && (name == null || o.getDescription().equals(name)));
    }

    @Test
    void sideEffectOnceAfterMismatch() {
        // name == null leaves the second filter out, a name keeps it: the decisions change from call to call, so a
        // kept template often does not fit, and the call goes on to the normal rendering with the value it already read
        AtomicInteger n = new AtomicInteger();
        String[] names = {null, "b", null, "O'Brien", null, "b"};
        for (int k = 0; k < names.length; k++) {
            String name = names[k];
            int before = n.get();
            long misses = misses();
            RenderedQuery cached = nextCntNamed(n, name).toHql();
            assertEquals(before + 1, n.get(), "toHql of call " + k);
            if (k == 1) assertEquals(misses + 1, misses());  // the template of name == null was tried and did not fit
            // the same query without the cache, from a counter at the same value
            sameAsWithoutCache(cached, nextCntNamed(new AtomicInteger(before), name).toHqlWithoutCache());
            List<Order> rows = nextCntNamed(n, name).toList();
            assertEquals(before + 2, n.get(), "toList of call " + k);
            int cnt = n.get();
            assertEquals(ids(orders.stream().filter(o -> o.getCnt() == cnt && (name == null || name.equals(o.getDescription()))).toList()),
                    ids(rows));
        }
    }

    @Test
    void sideEffectOncePerCall() {
        AtomicInteger n = new AtomicInteger();
        Supplier<SelectQuery<Order>> q = () -> qb.from(Order.class).where(o -> o.getCnt() == n.incrementAndGet());
        long hits = hits();
        for (int k = 1; k <= 3; k++) {
            List<Order> rows = q.get().toList();
            assertEquals(k, n.get());
            assertEquals(1, rows.size());
            assertEquals(k, rows.get(0).getCnt());
        }
        assertEquals(hits + 2, hits());
    }

    private SelectQuery<Item> itemsOf(Order order) {
        return qb.from(Item.class).where(i -> i.getOrder() == order);
    }

    @Test
    void unsavedEntityOnHit() {
        Order saved = orders.get(0);
        RenderedQuery first = itemsOf(saved).toHql();
        assertEquals("select e0 from Item e0 where e0.order = :p1", first.hql());
        long misses = misses();
        Order unsaved = new Order();
        // the replay runs the same check (D82): LQL-4048 on both calls, before the slow path
        assertEquals("LQL-4048", assertThrows(LambdaQLException.class, () -> itemsOf(unsaved).toList()).code());
        assertEquals("LQL-4048", assertThrows(LambdaQLException.class, () -> itemsOf(unsaved).toList()).code());
        assertEquals(misses, misses());
        assertEquals("LQL-4048", assertThrows(LambdaQLException.class, () -> itemsOf(unsaved).toHqlWithoutCache()).code());
        long hits = hits();
        assertEquals(1, itemsOf(saved).toList().size());
        assertEquals(hits + 1, hits());
    }

    private SelectQuery<Order> withBigItem(int qty) {
        return qb.from(Order.class)
                .where((o, sub) -> sub.from(Item.class).where(i -> i.getOrder().getId() == o.getId() && i.getQty() > qty).exists());
    }

    private SelectJoinQuery<Order, Customer> gradeAtLeast(int g) {
        return qb.from(Order.class)
                .join(Customer.class, (o, c) -> o.getCustomer().getId() == c.getId())
                .where((o, c) -> c.getGrade() != null && c.getGrade() >= g);
    }

    @Test
    void subqueryAndJoin() {
        RenderedQuery first = withBigItem(10).toHql();
        assertEquals("select e0 from Order e0 where exists (select 1 from Item s1 where s1.order.id = e0.id and s1.qty > :p1)",
                first.hql());
        long hits = hits();
        RenderedQuery second = withBigItem(14).toHql();
        assertEquals(hits + 1, hits());
        sameAsWithoutCache(second, withBigItem(14).toHqlWithoutCache());
        assertEquals(Map.of("p1", 14), second.parameters());
        assertEquals(2, withBigItem(14).toList().size());

        String joined = "select e0 from Order e0 join Customer e1 on e0.customer.id = e1.id where e1.grade is not null and e1.grade >= :p1";
        assertEquals(joined, gradeAtLeast(5).toHql().hql());
        hits = hits();
        RenderedQuery lower = gradeAtLeast(2).toHql();
        assertEquals(hits + 1, hits());
        assertEquals(joined, lower.hql());
        assertEquals(Map.of("p1", 2), lower.parameters());
        assertEquals(ids(orders.stream().filter(o -> o.getCustomer() != null && o.getCustomer().getGrade() >= 2).toList()),
                ids(gradeAtLeast(2).toList()));
    }

    private ValueQuery<Stat> totalsOver(double t) {
        return qb.from(Order.class)
                .groupBy(o -> o.getCustomer().getId())
                .having(o -> Agg.sum(o.getPrice()) > t)
                .select(o -> new Stat(o.getCustomer().getId(), Agg.count(), Agg.sum(o.getPrice())));
    }

    @Test
    void groupHaving() {
        RenderedQuery first = totalsOver(200).toHql();
        assertEquals("select e0.customer.id, count(*), sum(e0.price) from Order e0 group by e0.customer.id"
                + " having sum(e0.price) > :p1", first.hql());
        long hits = hits();
        RenderedQuery second = totalsOver(100).toHql();
        assertEquals(hits + 1, hits());
        sameAsWithoutCache(second, totalsOver(100).toHqlWithoutCache());
        assertEquals(Map.of("p1", 100.0), second.parameters());
        List<Stat> rows = new ArrayList<>(totalsOver(250).toList());
        rows.sort(Comparator.comparing(Stat::customerId, Comparator.nullsFirst(Comparator.naturalOrder())));
        assertEquals(List.of(new Stat(2, 2, 330.0)), rows);
    }

    /** One row of a grouped join: a customer grade and the number of its orders. */
    record GradeCount(Integer grade, long count) {
    }

    private ValueQuery<GradeCount> gradesWithAtLeast(long n) {
        return qb.from(Order.class)
                .join(Customer.class, (o, c) -> o.getCustomer().getId() == c.getId())
                .groupBy((o, c) -> c.getGrade())
                .having((o, c) -> Agg.count() >= n)
                .select((o, c) -> new GradeCount(c.getGrade(), Agg.count()));
    }

    @Test
    void joinGroupHaving() {
        // the group keys and conditions of an explicit join (JoinGroups) are part of the shape too
        RenderedQuery first = gradesWithAtLeast(2).toHql();
        assertEquals("select e1.grade, count(*) from Order e0 join Customer e1 on e0.customer.id = e1.id"
                + " group by e1.grade having count(*) >= :p1", first.hql());
        long hits = hits();
        RenderedQuery second = gradesWithAtLeast(1).toHql();
        assertEquals(hits + 1, hits());
        sameAsWithoutCache(second, gradesWithAtLeast(1).toHqlWithoutCache());
        assertEquals(Map.of("p1", 1L), second.parameters());
        Map<Integer, Long> perGrade = orders.stream().filter(o -> o.getCustomer() != null)
                .collect(Collectors.groupingBy(o -> o.getCustomer().getGrade(), Collectors.counting()));
        for (long n : new long[]{1, 2}) {
            List<GradeCount> expected = perGrade.entrySet().stream().filter(e -> e.getValue() >= n)
                    .map(e -> new GradeCount(e.getKey(), e.getValue()))
                    .sorted(Comparator.comparing(GradeCount::grade)).toList();
            List<GradeCount> rows = new ArrayList<>(gradesWithAtLeast(n).toList());
            rows.sort(Comparator.comparing(GradeCount::grade));
            assertEquals(expected, rows);
        }
    }

    /** Three optional filters: each one is left out when its value is null, so the shape has 8 variants. */
    private static SelectQuery.Where<Order> search(Double min, Double max, String d) {
        return o -> (min == null || o.getPrice() > min) && (max == null || o.getPrice() < max)
                && (d == null || o.getDescription().equals(d));
    }

    private SelectQuery<Order> searched(Double min, Double max, String d) {
        return qb.from(Order.class).where(search(min, max, d));
    }

    @Test
    void atMostFourVariants() {
        Object[][] variants = {
                {null, null, null}, {100.0, null, null}, {null, 200.0, null}, {null, null, "a"},
                {100.0, 200.0, null}, {100.0, null, "a"}, {null, 200.0, "a"}, {100.0, 200.0, "a"},
        };
        Class<?> anchor = search(null, null, null).getClass();
        long misses = misses();
        for (int k = 0; k < 4; k++) {
            Object[] v = variants[k];
            sameAsWithoutCache(searched((Double) v[0], (Double) v[1], (String) v[2]).toHql(),
                    searched((Double) v[0], (Double) v[1], (String) v[2]).toHqlWithoutCache());
        }
        assertEquals(misses + 4, misses());
        assertEquals(List.of(4), qb.from(Order.class).context().keptShapes(anchor));
        // the fifth variant is never kept: it misses on every call, and the result stays right
        long hits = hits();
        for (int k = 0; k < 2; k++) {
            RenderedQuery fifth = searched(100.0, 200.0, null).toHql();
            sameAsWithoutCache(fifth, searched(100.0, 200.0, null).toHqlWithoutCache());
            assertEquals("select e0 from Order e0 where e0.price > :p1 and e0.price < :p2", fifth.hql());
        }
        assertEquals(hits, hits());
        assertEquals(misses + 6, misses());
        assertEquals(ids(orders.stream().filter(o -> o.getPrice() > 100.0 && o.getPrice() < 200.0).toList()),
                ids(searched(100.0, 200.0, null).toList()));
        // the sixth to eighth variants too: rendered without the cache (no recording), and the list stays at 4
        for (int round = 0; round < 2; round++) {
            for (int k = 4; k < variants.length; k++) {
                Object[] v = variants[k];
                sameAsWithoutCache(searched((Double) v[0], (Double) v[1], (String) v[2]).toHql(),
                        searched((Double) v[0], (Double) v[1], (String) v[2]).toHqlWithoutCache());
            }
        }
        assertEquals(hits, hits());
        assertEquals(List.of(4), qb.from(Order.class).context().keptShapes(anchor));
        // the four kept variants still hit
        for (int k = 0; k < 4; k++) {
            Object[] v = variants[k];
            searched((Double) v[0], (Double) v[1], (String) v[2]).toHql();
        }
        assertEquals(hits + 4, hits());
    }

    /** One word filter; a loop adds it once per word, so each number of words is a new shape of the same lambda class. */
    private static SelectQuery.Where<Order> hasWord(String w) {
        return o -> o.getDescription().contains(w);
    }

    private SelectQuery<Order> withWords(int n) {
        SelectQuery<Order> q = qb.from(Order.class);
        for (int i = 0; i < n; i++) q = q.where(hasWord("w" + i));
        return q;
    }

    @Test
    void atMostSixtyFourShapesPerLambdaClass() {
        Class<?> anchor = hasWord("x").getClass();
        for (int round = 0; round < 2; round++) {
            for (int n = 1; n <= 70; n++) {
                sameAsWithoutCache(withWords(n).toHql(), withWords(n).toHqlWithoutCache());
            }
        }
        List<Integer> kept = qb.from(Order.class).context().keptShapes(anchor);
        assertEquals(64, kept.size(), "kept shapes: " + kept.size());
        assertTrue(kept.stream().allMatch(size -> size == 1), kept.toString());
        // a shape that was kept still hits; one over the limit is rendered on every call
        long hits = hits(), misses = misses();
        withWords(1).toHql();
        assertEquals(hits + 1, hits());
        RenderedQuery over = withWords(70).toHql();
        assertEquals(misses + 1, misses());
        sameAsWithoutCache(over, withWords(70).toHqlWithoutCache());
        assertEquals(64, qb.from(Order.class).context().keptShapes(anchor).size());
    }

    private SelectQuery<Order> byPriceRepeated(Double min) {
        return qb.from(Order.class).where(o -> o.getPrice() > min);
    }

    @Test
    void repeatedShapeKeepsOneEntry() {
        long misses = misses(), hits = hits();
        for (int i = 0; i < 100; i++) {
            RenderedQuery q = byPriceRepeated((double) i).toHql();
            assertEquals(Map.of("p1", (double) i), q.parameters());
        }
        assertTrue(misses() - misses <= 1, "misses: " + (misses() - misses));
        assertTrue(hits() - hits >= 99, "hits: " + (hits() - hits));
    }

    @Test
    void loaderRule() {
        assertFalse(ShapeKey.sameLoader(List.of(String.class, HqlShapeCacheTest.class)));
        assertTrue(ShapeKey.sameLoader(List.of(HqlShapeCacheTest.class, SelectQueryTest.class)));
    }

    private SelectQuery<Order> byPriceOff(Double min) {
        return qb.from(Order.class).where(o -> o.getPrice() > min);
    }

    @Test
    void cacheOffByProperty() {
        // lambdaql.hqlCache=false turns the cache off; anything else (or no value) keeps it on
        assertTrue(QueryContext.cacheEnabled(null));
        assertTrue(QueryContext.cacheEnabled("true"));
        assertTrue(QueryContext.cacheEnabled(""));
        assertFalse(QueryContext.cacheEnabled("false"));
        assertEquals(QueryContext.cacheEnabled(System.getProperty("lambdaql.hqlCache")), QueryContext.HQL_CACHE);
        // without a cache the renderer works as before and does not touch the counters
        long hits = hits(), misses = misses();
        for (int i = 0; i < 3; i++) {
            RenderedQuery q = byPriceOff(100.0 + i).toHqlWithoutCache();
            assertEquals("select e0 from Order e0 where e0.price > :p1", q.hql());
            assertEquals(Map.of("p1", 100.0 + i), q.parameters());
        }
        assertEquals(hits, hits());
        assertEquals(misses, misses());
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
