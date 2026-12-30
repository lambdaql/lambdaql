package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lambdaql.Agg;
import org.lambdaql.exception.LambdaQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lambdaql.query.By.desc;

/** {@code BigDecimal} columns and values in conditions, updates, inserts and upserts, on every supported Hibernate. */
@SpringBootTest(classes = RowMeaningTest.Context.class)
@ActiveProfiles("test")
class BigDecimalTest {

    @Autowired
    private EntityManagerFactory emf;

    private QueryBuilder qb;

    @BeforeEach
    void seed() {
        qb = new QueryBuilder(emf);
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("delete from Ledger").executeUpdate();
            em.getTransaction().commit();
        } finally {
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

    private List<Long> ids(SelectQuery<Ledger> q) {
        return q.toList().stream().map(Ledger::getId).sorted().toList();
    }

    private BigDecimal amount(long id) {
        return qb.from(Ledger.class).where(l -> l.getId() == id).one().orElseThrow().getAmount();
    }

    @Test
    void conditions() {
        BigDecimal low = new BigDecimal("10.5"), high = new BigDecimal("20");
        assertEquals(List.of(1L), ids(qb.from(Ledger.class).where(l -> l.getAmount().equals(low))));
        assertEquals(List.of(2L, 3L), ids(qb.from(Ledger.class).where(l -> l.getAmount().compareTo(low) > 0)));
        assertEquals(List.of(1L, 2L), ids(qb.from(Ledger.class).where(l -> l.getAmount().compareTo(high) <= 0)));
        List<BigDecimal> list = List.of(low, high);
        assertEquals(List.of(1L, 2L), ids(qb.from(Ledger.class).where(l -> list.contains(l.getAmount()))));
        assertEquals(List.of(3L), ids(qb.from(Ledger.class).where(l -> !list.contains(l.getAmount()))));
    }

    @Test
    void capturedValuesComparedInJava() {
        BigDecimal x = new BigDecimal("9007199254740993"), y = new BigDecimal("9007199254740992");
        assertEquals(3, qb.from(Ledger.class).where(l -> x.compareTo(y) > 0 && l.getCnt() > 0).count());
        assertEquals(0, qb.from(Ledger.class).where(l -> x.equals(y) && l.getCnt() > 0).count());
    }

    @Test
    void updateAndUpsert() {
        BigDecimal value = new BigDecimal("99.99"), other = new BigDecimal("5.25");
        assertEquals(1, qb.update(Ledger.class).set(l -> l.setAmount(value)).where(l -> l.getId() == 1L).execute());
        assertEquals(0, value.compareTo(amount(1)));
        qb.upsert(Ledger.class).values(l -> {
            l.setId(2L);
            l.setAmount(other);
        }).execute();
        assertEquals(0, other.compareTo(amount(2)));
    }

    /** One ledger with calculated money. */
    record Line(Long id, BigDecimal total) {
    }

    /** The money of all ledgers. */
    record Money(BigDecimal total) {
    }

    private static void same(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), expected + " / " + actual);
    }

    @Test
    void arithmeticInWhere() {
        // @start region="decimal-where"
        BigDecimal fee = new BigDecimal("0.5"), limit = new BigDecimal("20.5");
        // BigDecimal methods become SQL operators; compareTo is the comparison. The cast keeps all decimals of fee
        SelectQuery<Ledger> q = qb.from(Ledger.class).where(l -> l.getAmount().add(fee).compareTo(limit) >= 0);
        assertEquals("select e0 from Ledger e0 where (e0.amount + cast(:p1 as BigDecimal(38,10))) >= :p2", q.toHql().hql());
        // @end
        assertEquals(List.of(2L, 3L), ids(q));
        assertEquals(List.of(1L), ids(qb.from(Ledger.class).where(l -> l.getAmount().subtract(limit).compareTo(BigDecimal.ZERO) < 0 && l.getCnt() == 1)));
        assertEquals(List.of(1L), ids(qb.from(Ledger.class).where(l -> l.getAmount().negate().compareTo(new BigDecimal("-15")) > 0)));
    }

    @Test
    void priceTimesQuantity() {
        // @start region="decimal-select"
        // a whole-number column becomes a BigDecimal with BigDecimal.valueOf
        ValueQuery<Line> q = qb.from(Ledger.class)
                .orderBy(l -> desc(l.getAmount().multiply(BigDecimal.valueOf(l.getCnt()))))
                .select(l -> new Line(l.getId(), l.getAmount().multiply(BigDecimal.valueOf(l.getCnt()))));
        assertEquals("select e0.id, (e0.amount * e0.cnt) from Ledger e0 order by (e0.amount * e0.cnt) desc nulls last", q.toHql().hql());
        // @end
        List<Line> rows = q.toList();
        assertEquals(List.of(3L, 2L, 1L), rows.stream().map(Line::id).toList());
        same("90.75", rows.get(0).total());
        same("40", rows.get(1).total());

        // @start region="decimal-sum"
        ValueQuery<Money> sum = qb.from(Ledger.class)
                .select(l -> new Money(Agg.sum(l.getAmount().multiply(BigDecimal.valueOf(l.getCnt())))));
        assertEquals("select sum((e0.amount * e0.cnt)) from Ledger e0", sum.toHql().hql());
        // @end
        same("141.25", sum.one().orElseThrow().total());
    }

    @Test
    void wholeNumberWithCapturedFraction() {
        BigDecimal rate = new BigDecimal("1.5");
        ValueQuery<Line> q = qb.from(Ledger.class).where(l -> l.getId() == 3)
                .select(l -> new Line(l.getId(), BigDecimal.valueOf(l.getCnt()).multiply(rate)));
        assertEquals("select e0.id, (e0.cnt * cast(:p1 as BigDecimal(38,10))) from Ledger e0 where e0.id = 3L", q.toHql().hql());
        same("4.5", q.one().orElseThrow().total());
        assertEquals(List.of(2L, 3L), ids(qb.from(Ledger.class).where(l -> BigDecimal.valueOf(l.getCnt()).compareTo(rate) > 0)));
        assertEquals(List.of(2L, 3L), ids(qb.from(Ledger.class).where(l -> new BigDecimal(l.getCnt()).compareTo(rate) > 0)));
        BigDecimal one = qb.from(Ledger.class).where(l -> l.getId() == 3).select(l -> BigDecimal.valueOf(l.getCnt())).one().orElseThrow();
        same("3", one);
        // the sum of a whole-number column is a whole number in SQL too
        same("9", qb.from(Ledger.class).select(l -> new Money(BigDecimal.valueOf(Agg.sum(l.getCnt())).multiply(rate))).one().orElseThrow().total());
    }

    @Test
    void precisionIsKept() {
        // three decimals of the value and two of the column: nothing is rounded before the comparison
        BigDecimal rate = new BigDecimal("1.001"), exact = new BigDecimal("30.28025");
        assertEquals(List.of(3L), ids(qb.from(Ledger.class).where(l -> l.getAmount().multiply(rate).compareTo(exact) == 0)));
        same("30.28025", qb.from(Ledger.class).where(l -> l.getId() == 3).select(l -> l.getAmount().multiply(rate)).one().orElseThrow());
        // more than 10 decimals or 28 digits: the value is a literal, so no digit is lost
        BigDecimal fine = new BigDecimal("0.000000000001"), big = new BigDecimal("12345678901234567890123456789");
        ValueQuery<BigDecimal> small = qb.from(Ledger.class).where(l -> l.getId() == 2).select(l -> l.getAmount().multiply(fine));
        assertEquals("select (e0.amount * 0.000000000001BD) from Ledger e0 where e0.id = 2L", small.toHql().hql());
        same("0.00000000002", small.one().orElseThrow());
        assertEquals("select e0 from Ledger e0 where (e0.amount + 12345678901234567890123456789BD) > :p1",
                qb.from(Ledger.class).where(l -> l.getAmount().add(big).compareTo(fine) > 0).toHql().hql());
    }

    @Test
    void wholeNumberColumns() {
        java.math.BigInteger three = java.math.BigInteger.valueOf(3);
        assertEquals(List.of(2L, 3L), ids(qb.from(Ledger.class)
                .where(l -> java.math.BigInteger.valueOf(l.getCnt()).multiply(three).compareTo(three) > 0)));
        // two whole-number columns: the result is still a BigDecimal
        same("9", qb.from(Ledger.class).where(l -> l.getId() == 3)
                .select(l -> BigDecimal.valueOf(l.getCnt()).multiply(BigDecimal.valueOf(l.getCnt()))).one().orElseThrow());
    }

    @Test
    void doubleOfDecimal() {
        double half = 10.25;
        SelectQuery<Ledger> q = qb.from(Ledger.class).where(l -> l.getAmount().doubleValue() > half);
        assertEquals("select e0 from Ledger e0 where cast(e0.amount as Double) > :p1", q.toHql().hql());
        assertEquals(List.of(1L, 2L, 3L), ids(q));
    }

    @Test
    void bulkUpdate() {
        // @start region="decimal-update"
        BigDecimal rate = new BigDecimal("1.1");
        ExecutableUpdate<Ledger> u = qb.update(Ledger.class)
                .set(l -> l.setAmount(l.getAmount().multiply(rate)))
                .where(l -> l.getCnt() >= 2);
        assertEquals("update Ledger e0 set e0.amount = (e0.amount * cast(:p1 as BigDecimal(38,10))) where e0.cnt >= 2", u.toHql().hql());
        // @end
        assertEquals(2, u.execute());
        same("10.50", amount(1));
        same("22.00", amount(2));
    }

    @Test
    void refusedMethods() {
        // the scale of a division and the rounding of a fraction differ between databases
        BigDecimal two = new BigDecimal("2");
        for (var q : List.<org.junit.jupiter.api.function.Executable>of(
                () -> qb.from(Ledger.class).where(l -> l.getAmount().divide(two).compareTo(two) > 0),
                () -> qb.from(Ledger.class).where(l -> l.getAmount().intValue() > 2),
                () -> qb.from(Ledger.class).where(l -> l.getAmount().remainder(two).compareTo(two) > 0),
                () -> qb.from(Ledger.class).where(l -> l.getAmount().setScale(1).compareTo(two) > 0),
                () -> qb.from(Ledger.class).where(l -> BigDecimal.valueOf(l.getAmount().doubleValue()).compareTo(two) > 0))) {
            LambdaQLException e = assertThrows(LambdaQLException.class, q);
            assertEquals("LQL-3008", e.code());
        }
    }
}
