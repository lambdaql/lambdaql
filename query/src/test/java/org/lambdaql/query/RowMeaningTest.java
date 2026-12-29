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

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.lambdaql.query.By.asc;
import static org.lambdaql.query.By.desc;

/**
 * The rows of a query are the rows for which the lambda is true in Java: columns behind missing associations and left joins,
 * numbers in calculations, captured values, keyset paging and derived tables. Every test compares the result with the rows
 * worked out by hand from the seeded data.
 */
@SpringBootTest(classes = RowMeaningTest.Context.class)
@ActiveProfiles("test")
class RowMeaningTest {

    @EnableAutoConfiguration
    @AutoConfigurationPackage
    static class Context {}

    @Autowired EntityManagerFactory emf;
    QueryBuilder qb;
    long a, b, c;

    @BeforeEach
    void seed() {
        qb = new QueryBuilder(emf);
        EntityManager em = emf.createEntityManager();
        em.getTransaction().begin();
        for (String e : List.of("Payment", "OrderLine", "Item", "Order", "Customer", "Archive", "VOrder", "StampedOrder"))
            em.createQuery("delete from " + e).executeUpdate();
        Customer kim = new Customer(1, "Kim", null), lee = new Customer(2, "Lee", null), park = new Customer(3, "Park", null);
        kim.setGrade(3);
        em.persist(kim); em.persist(lee); em.persist(park);
        Order x = order(10.0, 1, 5, "a", 5.7, kim), y = order(5.9, 1, 1, null, null, null), z = order(7.5, 5, 2, "b", 1.5, lee);
        em.persist(x); em.persist(y); em.persist(z);
        OrderLine line = new OrderLine(x, "m 1");
        em.persist(line);
        em.persist(new Payment(1L, line));
        em.persist(new Payment(2L, null));
        em.getTransaction().commit();
        em.close();
        a = x.getId(); b = y.getId(); c = z.getId();
    }

    static Order order(double price, int status, Integer cnt, String d, Double total, Customer cu) {
        Order o = new Order();
        o.setPrice(price); o.setStatus((short) status); o.setCnt(cnt); o.setDescription(d); o.setTotal(total); o.setCustomer(cu);
        return o;
    }

    static List<Long> ids(List<Order> l) { return l.stream().map(Order::getId).sorted().toList(); }

    // ---- join planner

    @Test
    void functionOnAssociationPathInOr() {
        var plain = qb.from(Order.class).where(o -> o.getStatus() == 1 || o.getCustomer().getName().equals("Lee"));
        var fn = qb.from(Order.class).where(o -> o.getStatus() == 1 || o.getCustomer().getName().toLowerCase().equals("lee"));
        assertEquals(ids(plain.toList()), ids(fn.toList()));
    }

    @Test
    void functionInUpdate() {
        var u = qb.update(Order.class).set(o -> o.setProduct("P")).where(o -> o.getStatus() == 1 || o.getCustomer().getName().toLowerCase().equals("lee"));
        assertEquals(3, u.execute());
    }

    @Test
    void lengthNullGuard() {
        var q = qb.from(Order.class).where(o -> o.getCustomer() == null || o.getCustomer().getName().length() > 100);
        assertEquals(List.of(b), ids(q.toList()));
    }

    @Test
    void antiJoinById() {
        var q = qb.from(Customer.class).leftJoin(Order.class, (cu, o) -> o.getCustomer() == cu).where((cu, o) -> o.getId() == null);
        assertEquals(List.of("Park"), q.toList().stream().map(Customer::getName).toList());
    }

    @Test
    void notNullOnLeftJoined() {
        var q = qb.from(Customer.class).leftJoin(Order.class, (cu, o) -> o.getCustomer() == cu).where((cu, o) -> o.getId() != null);
        assertEquals(2, q.toList().size());
    }
    record LineRow(Integer cu, Double price) {}

    @Test
    void requiredPathFromLeftJoinedRootInSelect() {
        var q = qb.from(Order.class).leftJoin(OrderLine.class, (o, l) -> l.getOrder() == o)
                .select((o, l) -> new LineRow((int) o.getStatus(), l.getOrder().getPrice()));
        assertEquals(3, q.toList().size());
    }

    @Test
    void requiredPathFromLeftJoinedRootInWhere() {
        var q = qb.from(Order.class).leftJoin(OrderLine.class, (o, l) -> l.getOrder() == o)
                .where((o, l) -> o.getStatus() == 5 || l.getOrder().getPrice() == 10.0);
        assertEquals(List.of(a, c), ids(q.toList()));
    }

    @Test
    void requiredAfterOptionalSelect() {
        var q = qb.from(Payment.class).select(p -> p.getLine().getOrder().getPrice());
        assertEquals(2, q.toList().size());
    }

    @Test
    void requiredAfterOptionalOrderBy() {
        var q = qb.from(Payment.class).orderBy(p -> asc(p.getLine().getOrder().getPrice()));
        assertEquals(2, q.toList().size());
    }

    @Test
    void requiredAfterOptionalWhere() {
        var q = qb.from(Payment.class).where(p -> p.getId() == 2L || p.getLine().getOrder().getPrice() == 10.0);
        assertEquals(2, q.toList().size());
    }

    @Test
    void requiredAfterOptionalSelectEntity() {
        var q = qb.from(Payment.class).select(p -> p.getLine().getOrder());
        assertEquals(2, q.toList().size());
    }

    @Test
    void onPathOfJoinedRootIsRefused() {
        // the join of o.getCustomer() can only come after the join of o
        var q = qb.from(Customer.class).leftJoin(Order.class, (cu, o) -> o.getCustomer().getName() == cu.getName());
        assertEquals("LQL-4066", assertThrows(LambdaQLException.class, () -> q.toHql()).code());
        var sub = qb.from(Customer.class).where((x, s) -> s.from(Customer.class)
                .join(Order.class, (cu, o) -> o.getCustomer().getName() == cu.getName()).exists());
        assertEquals("LQL-4066", assertThrows(LambdaQLException.class, () -> sub.toHql()).code());
    }

    // ---- casts and numbers

    @Test
    void castThatCutsTheFractionIsRefused() {
        assertEquals("LQL-3077", assertThrows(LambdaQLException.class, () -> qb.from(Order.class).where(o -> (int) o.getPrice() == 5)).code());
        assertEquals("LQL-3077", assertThrows(LambdaQLException.class, () -> qb.from(Order.class).where(o -> o.getTotal().intValue() == 5)).code());
        assertEquals("LQL-3077", assertThrows(LambdaQLException.class, () -> qb.update(Order.class).set(o -> o.setCnt((int) (o.getCnt() * 1.5)))).code());
        // whole-number casts keep the value
        assertEquals("select e0 from Order e0 where (e0.status + 1) = 2",
                qb.from(Order.class).where(o -> (short) (o.getStatus() + 1) == 2).toHql().hql());
        assertEquals("select e0 from Order e0 where e0.cnt > 1", qb.from(Order.class).where(o -> (long) o.getCnt() > 1L).toHql().hql());
    }



    @Test
    void wideningCastDivision() {   // 5/2=2.5  a: cnt 5 status 1 =5; b: 1; c: 2/5=0.4
        var q = qb.from(Order.class).where(o -> (double) o.getCnt() / o.getStatus() > 0.3);
        assertEquals(List.of(a, b, c), ids(q.toList()));
    }

    @Test
    void doubleConstantBecomesInt() {   // cnt >= status / 2.0 : a 5>=.5; b 1>=.5; c 2 >= 2.5 false
        var q = qb.from(Order.class).where(o -> o.getCnt() >= o.getStatus() / 2.0);
        assertEquals(List.of(a, b), ids(q.toList()));
    }

    @Test
    void capturedDoubleBecomesInt() {
        double d = 2.0;
        var q = qb.from(Order.class).where(o -> o.getCnt() >= o.getStatus() / d);
        assertEquals(List.of(a, b), ids(q.toList()));
    }

    @Test
    void intConstantBecomesDouble() {   // c: total 1.5 > 5/2... use status: price 7.5; total(1.5) < status/2(=2)
        var q = qb.update(Order.class).set(o -> o.setPrice(o.getStatus() / 2)).where(o -> o.getId() == c);
        q.execute();
        // "/" on a whole-number column follows the database: 5 / 2 is 2 on H2 and PostgreSQL, 2.5 on the others
        double half = List.of("h2", "postgresql").contains(System.getProperty("lql.db", "h2")) ? 2.0 : 2.5;
        assertEquals(half, qb.from(Order.class).where(o -> o.getId() == c).one().get().getPrice());
    }

    @Test
    void capturedLongCompare() {
        long x = 9007199254740993L, y = 9007199254740992L;
        var q = qb.from(Order.class).where(o -> x == y && o.getStatus() == 1);
        assertEquals(0, q.toList().size());
    }

    @Test
    void capturedLongOrder() {
        long x = 9007199254740993L, y = 9007199254740992L;
        var q = qb.from(Order.class).where(o -> x > y && o.getStatus() == 1);
        assertEquals(2, q.toList().size());
    }

    @Test
    void minLiterals() {
        assertEquals(3, qb.from(Order.class).where(o -> o.getId() > Long.MIN_VALUE).toList().size());
        assertEquals(3, qb.from(Order.class).where(o -> o.getCnt() > Integer.MIN_VALUE).toList().size());
    }
    // ---- evaluation count

    @Test
    void hostEvaluatedOnce() {
        AtomicInteger n = new AtomicInteger();
        var q = qb.from(Order.class).where(o -> o.getCnt() == n.incrementAndGet());
        q.toList();
        assertEquals(1, n.get());
    }

    @Test
    void ignoreKeyEvaluatedTwice() {
        AtomicLong seq = new AtomicLong(100);
        qb.insert(Archive.class).values(x -> { x.setId(102L); x.setPrice(1.0); }).execute();
        var q = qb.insert(Archive.class).values(x -> { x.setId(seq.incrementAndGet()); x.setPrice(2.0); }).onConflict(x -> x.getId()).ignore();
        assertEquals(1, q.execute(), "id 101 is free, so the row must be inserted");
    }
    // ---- keyset
    record CuOrder(String name, Long orderId, Double price) {}

    @Test
    void keysetNonNullColumnOfLeftJoinedRoot() {
        java.util.function.Supplier<ValueQuery<CuOrder>> q = () -> qb.from(Customer.class).leftJoin(Order.class, (cu, o) -> o.getCustomer() == cu)
                .orderBy((cu, o) -> desc(o.getPrice())).select((cu, o) -> new CuOrder(cu.getName(), o.getId(), o.getPrice()));
        var all = q.get().limit(10).toList();
        var h = q.get().afterKeys(7.5, 2, c).limit(10);
        assertEquals(all.subList(2, 3), h.toList());
    }

    @Test
    void keysetNullFirst() {
        var q = qb.from(Customer.class).leftJoin(Order.class, (cu, o) -> o.getCustomer() == cu)
                .orderBy((cu, o) -> asc(o.getPrice())).select((cu, o) -> new CuOrder(cu.getName(), o.getId(), o.getPrice()));
        var h = q.afterKeys(null, 3, null).limit(10);
        assertEquals(2, h.toList().size());
    }
    // ---- subquery

    @Test
    void scalarFirstThroughNullableAssociation() {
        // the cheapest order has no customer: its customer name is NULL, so no customer matches
        var q = qb.from(Customer.class).where((cu, sub) -> cu.getName() == sub.from(Order.class).orderBy(o -> asc(o.getPrice()))
                .limit(1).select(o -> o.getCustomer().getName()).first());
        assertEquals(0, q.toList().size());
    }
    // ---- derived
    record Diff(Double price, Double total) { Diff(Double total, Double price, String tag) { this(price, total); } }

    @Test
    void derivedWithSecondConstructorIsRefused() {
        ValueQuery<Diff> rows = qb.from(Order.class).select(o -> new Diff(o.getTotal(), o.getPrice(), o.getDescription()));
        assertEquals(3, rows.toList().size());                 // on its own the query is right
        assertEquals("LQL-3078", assertThrows(LambdaQLException.class, () -> qb.from(rows)).code());
    }
    // ---- aggregate and limit

    @Test
    void limitAppliesToTheRowsOfTheResult() {
        // SQL: the aggregate gives one row, then the limit is applied to it
        assertEquals(3L, qb.from(Order.class).limit(1).select(o -> Agg.count()).one().get());
    }

    @Test
    void distinctThenSelect() {
        var q = qb.from(Order.class).distinct().select(o -> o.getStatus());
        assertEquals(2, q.toList().size());
    }

    @Test
    void upsertVersion() {
        qb.upsert(VOrder.class).values(v -> { v.setId(1L); v.setStatus(1); }).execute();
        Long v1 = qb.from(VOrder.class).one().get().getVersion();
        var u = qb.upsert(VOrder.class).values(v -> { v.setId(1L); v.setStatus(2); });
        u.execute();
        Long v2 = qb.from(VOrder.class).one().get().getVersion();
        assertNotEquals(v1, v2);
    }

    @Test
    void emptyNotInThroughAssociation() {
        List<String> empty = List.of(), one = List.of("zzz");
        assertEquals(ids(qb.from(Order.class).where(o -> !one.contains(o.getCustomer().getName())).toList()),
                ids(qb.from(Order.class).where(o -> !empty.contains(o.getCustomer().getName())).toList()));
        List<Integer> noIds = List.of(), otherIds = List.of(99);
        assertEquals(ids(qb.from(Order.class).where(o -> !otherIds.contains(o.getCustomer().getId())).toList()),
                ids(qb.from(Order.class).where(o -> !noIds.contains(o.getCustomer().getId())).toList()));
        // in an OR the other side still keeps the order without a customer
        assertEquals(List.of(a, b, c), ids(qb.from(Order.class).where(o -> o.getStatus() == 1 || !empty.contains(o.getCustomer().getName())).toList()));
    }

    @Test
    void literals() {
        for (String s : List.of("x")) assertNotNull(s);
        EntityManager em = emf.createEntityManager();
        em.getTransaction().begin();
        em.persist(order(1, 9, 1, "a\\'b", null, null));
        em.persist(order(1, 9, 1, "100%_!", null, null));
        em.persist(order(1, 9, 1, "a\nb:p1?1", null, null));
        em.getTransaction().commit(); em.close();
        assertEquals(1, qb.from(Order.class).where(o -> o.getDescription().equals("a\\'b")).toList().size());
        assertEquals(1, qb.from(Order.class).where(o -> o.getDescription().contains("0%_!")).toList().size());
        assertEquals(1, qb.from(Order.class).where(o -> o.getDescription().endsWith("\\'b")).toList().size());
        assertEquals(1, qb.from(Order.class).where(o -> o.getDescription().equals("a\nb:p1?1")).toList().size());
    }

    @Test
    void capturedFractionInCalculation() {   // cnt * 1.5: a 7.5, b 1.5, c 3
        double rate = 1.5;
        assertEquals(List.of(a, c), ids(qb.from(Order.class).where(o -> o.getCnt() * rate > 2).toList()));
        assertEquals("select e0 from Order e0 where (cast(e0.cnt as Double) * :p1) > 2.0",
                qb.from(Order.class).where(o -> o.getCnt() * rate > 2).toHql().hql());
    }

    @Test
    void averageOfTwoAggregates() {   // sum(cnt) = 8, 3 rows
        double avg = qb.from(Order.class).select(o -> (double) Agg.sum(o.getCnt()) / Agg.count()).one().get();
        assertEquals(8 / 3.0, avg, 1e-6);
    }

    @Test
    void capturedNumbersOfOtherTypes() {
        long whole = 5;
        double fraction = 5.0;
        assertEquals(2, qb.from(Order.class).where(o -> whole == fraction && o.getStatus() == 1).toList().size());
        assertEquals(0, qb.from(Order.class).where(o -> whole < fraction && o.getStatus() == 1).toList().size());
    }

    @Test
    void timeVersionOfUpsert() throws Exception {
        qb.upsert(StampedOrder.class).values(v -> { v.setId(1L); v.setStatus(1); }).execute();
        var before = qb.from(StampedOrder.class).one().get().getChangedAt();
        Thread.sleep(20);
        qb.upsert(StampedOrder.class).values(v -> { v.setId(1L); v.setStatus(2); }).execute();
        StampedOrder after = qb.from(StampedOrder.class).one().get();
        assertEquals(2, after.getStatus());
        assertTrue(after.getChangedAt().isAfter(before), before + " -> " + after.getChangedAt());
    }

    @Test
    void upsertWithOwnUpdateRaisesVersion() {
        for (int i = 0; i < 2; i++) {
            qb.insert(VOrder.class).values(v -> { v.setId(1L); v.setStatus(1); })
                    .onConflict(v -> v.getId()).update(v -> v.setStatus(v.getStatus() + 5)).execute();
        }
        VOrder v = qb.from(VOrder.class).one().get();
        assertEquals(6, v.getStatus());
        assertEquals(1L, v.getVersion());
    }

    @Test
    void wholeCalculationWithCapturedFraction() {   // cnt: a 5, b 1, c 2; status: a 1, b 1, c 5
        double limit = 3.5, whole = 4.0; float half = 2.5f;
        assertEquals(List.of(a, c), ids(qb.from(Order.class).where(o -> o.getCnt() * 2 > limit).toList()));
        assertEquals(List.of(a), ids(qb.from(Order.class).where(o -> o.getCnt() * 2 > whole).toList()));
        assertEquals(List.of(a, c), ids(qb.from(Order.class).where(o -> o.getCnt() + o.getStatus() > limit).toList()));
        assertEquals(List.of(a), ids(qb.from(Order.class).where(o -> -o.getCnt() < -limit).toList()));
        assertEquals(List.of(a, b, c), ids(qb.from(Order.class).where(o -> half > o.getDescription().length() || o.getCnt() == 1).toList()));
        assertEquals(List.of((short) 1), qb.from(Order.class).groupBy(o -> o.getStatus()).having(o -> Agg.sum(o.getCnt()) > limit)
                .select(o -> o.getStatus()).toList());
        double some = 0.5;
        assertEquals(2, qb.from(Customer.class).where((x, sub) -> sub.from(Order.class).where(o -> o.getCustomer() == x).count() > some)
                .toList().size());
        assertEquals("select e0 from Order e0 where cast((e0.cnt * 2) as Double) > :p1",
                qb.from(Order.class).where(o -> o.getCnt() * 2 > limit).toHql().hql());
    }
}
