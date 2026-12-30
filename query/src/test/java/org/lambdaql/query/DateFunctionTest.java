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

import java.time.LocalDateTime;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * java.time methods on an entity value become standard HQL functions (ROADMAP D94): {@code getYear()} is {@code year(x)},
 * {@code toLocalDate()} is a cast of {@code trunc(x, day)}, {@code plusDays(n)} is {@code timestampadd}. Each test checks the HQL and compares the
 * rows with the same calculation in Java.
 */
@SpringBootTest(classes = DateFunctionTest.Context.class)
@ActiveProfiles("test")
class DateFunctionTest {

    @Autowired
    private EntityManagerFactory emf;

    private QueryBuilder qb;

    @BeforeEach
    void seed() {
        qb = new QueryBuilder(emf);
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            for (String e : List.of("Item", "Order", "Customer", "Archive", "VOrder", "IdOrder")) {
                em.createQuery("delete from " + e).executeUpdate();
            }
            for (int month = 0; month <= 4; month++) {
                Order o = new Order();
                o.setStatus((short) month);
                o.setUpdateAt(month == 0 ? null : LocalDateTime.of(month == 4 ? 2027 : 2026, month, 10 + month, 9 + month, 30, 40));
                em.persist(o);
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    private List<Long> javaIds(Predicate<LocalDateTime> test) {
        EntityManager em = emf.createEntityManager();
        try {
            return em.createQuery("select o from Order o", Order.class).getResultList().stream()
                    .filter(o -> o.getUpdateAt() != null && test.test(o.getUpdateAt()))
                    .map(Order::getId).sorted(Comparator.naturalOrder()).toList();
        } finally {
            em.close();
        }
    }

    private static List<Long> ids(List<Order> list) {
        return list.stream().map(Order::getId).sorted(Comparator.naturalOrder()).toList();
    }

    /** One month with its number of orders. */
    record Month(int year, int month, long cnt) {
    }

    /** The parts of one time. */
    record Parts(int year, int month, int day, int hour, int minute, int second) {
    }

    @Test
    void partsInWhere() {
        // @start region="date-where"
        SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getUpdateAt().getYear() == 2026 && o.getUpdateAt().getMonthValue() >= 2);
        assertEquals("select e0 from Order e0 where year(e0.updateAt) = 2026 and month(e0.updateAt) >= 2", q.toHql().hql());
        // @end
        assertEquals(javaIds(t -> t.getYear() == 2026 && t.getMonthValue() >= 2), ids(q.toList()));
        int day = 12;
        assertEquals(javaIds(t -> t.getDayOfMonth() == day), ids(qb.from(Order.class).where(o -> o.getUpdateAt().getDayOfMonth() == day).toList()));
    }

    @Test
    void everyPart() {
        List<Parts> rows = qb.from(Order.class).where(o -> o.getStatus() == 3)
                .select(o -> new Parts(o.getUpdateAt().getYear(), o.getUpdateAt().getMonthValue(), o.getUpdateAt().getDayOfMonth(),
                        o.getUpdateAt().getHour(), o.getUpdateAt().getMinute(), o.getUpdateAt().getSecond()))
                .toList();
        assertEquals(List.of(new Parts(2026, 3, 13, 12, 30, 40)), rows);
    }

    @Test
    void secondIsCutNotRounded() {
        EntityManager em = emf.createEntityManager();
        em.getTransaction().begin();
        Order o = new Order();
        o.setStatus((short) 9);
        o.setUpdateAt(LocalDateTime.of(2026, 5, 1, 1, 2, 3, 700_000_000));
        em.persist(o);
        em.getTransaction().commit();
        em.close();
        assertEquals(3, qb.from(Order.class).where(x -> x.getStatus() == 9).select(x -> x.getUpdateAt().getSecond()).one().orElseThrow());
        assertEquals(1, qb.from(Order.class).where(x -> x.getStatus() == 9 && x.getUpdateAt().getSecond() == 3).count());
    }

    @Test
    void monthlyTotals() {
        // @start region="date-group"
        ValueQuery<Month> q = qb.from(Order.class)
                .where(o -> o.getUpdateAt() != null)
                .groupBy(o -> List.of(o.getUpdateAt().getYear(), o.getUpdateAt().getMonthValue()))
                .select(o -> new Month(o.getUpdateAt().getYear(), o.getUpdateAt().getMonthValue(), Agg.count()));
        assertEquals("select year(e0.updateAt), month(e0.updateAt), count(*) from Order e0 where e0.updateAt is not null"
                + " group by year(e0.updateAt), month(e0.updateAt)", q.toHql().hql());
        // @end
        assertEquals(List.of(new Month(2026, 1, 1), new Month(2026, 2, 1), new Month(2026, 3, 1), new Month(2027, 4, 1)),
                q.toList().stream().sorted(Comparator.comparing(Month::year).thenComparing(Month::month)).toList());
    }

    /** One day with its number of orders. */
    record Day(LocalDate day, long cnt) {
    }

    @Test
    void dateOfTime() {
        LocalDate day = LocalDate.of(2026, 2, 12);
        // @start region="to-local-date"
        SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getUpdateAt().toLocalDate().equals(day));
        assertEquals("select e0 from Order e0 where cast(trunc(e0.updateAt, day) as LocalDate) = :p1", q.toHql().hql());
        // @end
        assertEquals(javaIds(t -> t.toLocalDate().equals(day)), ids(q.toList()));
        assertEquals(javaIds(t -> t.toLocalDate().isAfter(day)), ids(qb.from(Order.class).where(o -> o.getUpdateAt().toLocalDate().isAfter(day)).toList()));
        ValueQuery<Day> days = qb.from(Order.class).where(o -> o.getUpdateAt() != null)
                .groupBy(o -> o.getUpdateAt().toLocalDate())
                .select(o -> new Day(o.getUpdateAt().toLocalDate(), Agg.count()));
        assertEquals(List.of(LocalDate.of(2026, 1, 11), day, LocalDate.of(2026, 3, 13), LocalDate.of(2027, 4, 14)),
                days.toList().stream().map(Day::day).sorted().toList());
    }

    @Test
    void plusAndMinus() {
        LocalDateTime now = LocalDateTime.of(2026, 3, 1, 0, 0);
        // @start region="plus-days"
        // orders whose 30 days are over
        SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getUpdateAt().plusDays(30).isBefore(now));
        assertEquals("select e0 from Order e0 where timestampadd(day, 30, e0.updateAt) < :p1", q.toHql().hql());
        // @end
        assertEquals(javaIds(t -> t.plusDays(30).isBefore(now)), ids(q.toList()));
        int n = 20;
        SelectQuery<Order> captured = qb.from(Order.class).where(o -> o.getUpdateAt().minusDays(n).isBefore(now));
        assertEquals("select e0 from Order e0 where timestampadd(day, :p1, e0.updateAt) < :p2", captured.toHql().hql());
        assertEquals(javaIds(t -> t.minusDays(n).isBefore(now)), ids(captured.toList()));
        LocalDate today = now.toLocalDate();
        SelectQuery<Order> months = qb.from(Order.class).where(o -> o.getUpdateAt().toLocalDate().plusMonths(1).isBefore(today));
        assertEquals("select e0 from Order e0 where timestampadd(month, 1, cast(trunc(e0.updateAt, day) as LocalDate)) < :p1", months.toHql().hql());
        assertEquals(javaIds(t -> t.toLocalDate().plusMonths(1).isBefore(today)), ids(months.toList()));
        assertEquals(javaIds(t -> t.toLocalDate().minusYears(1).isBefore(today)),
                ids(qb.from(Order.class).where(o -> o.getUpdateAt().toLocalDate().minusYears(1).isBefore(today)).toList()));
        // a number from a column
        SelectQuery<Order> column = qb.from(Order.class).where(o -> o.getUpdateAt().plusDays(o.getStatus()).isBefore(now));
        assertEquals("select e0 from Order e0 where timestampadd(day, e0.status, e0.updateAt) < :p1", column.toHql().hql());
        assertEquals(2, column.count());
        for (int hours : new int[]{0, 20}) {
            LocalDateTime later = qb.from(Order.class).where(o -> o.getStatus() == 1)
                    .select(o -> o.getUpdateAt().plusHours(hours).minusMinutes(31).plusSeconds(5)).one().orElseThrow();
            assertEquals(LocalDateTime.of(2026, 1, 11, 10, 30, 40).plusHours(hours).minusMinutes(31).plusSeconds(5), later);
        }
        LocalDate week = qb.from(Order.class).where(o -> o.getStatus() == 1).select(o -> o.getUpdateAt().toLocalDate().plusWeeks(1)).one().orElseThrow();
        assertEquals(LocalDate.of(2026, 1, 18), week);
    }

    @Test
    void monthsStopAtTheMonthEnd() {
        for (LocalDate day : List.of(LocalDate.of(2026, 1, 31), LocalDate.of(2026, 2, 28))) {
            LocalDateTime time = day.atTime(10, 30, 40);
            qb.update(Order.class).set(o -> o.setUpdateAt(time)).where(o -> o.getStatus() == 1).execute();
            assertEquals(day.plusMonths(1), qb.from(Order.class).where(o -> o.getStatus() == 1).select(o -> o.getUpdateAt().toLocalDate().plusMonths(1)).one().orElseThrow());
            assertEquals(day.minusMonths(2), qb.from(Order.class).where(o -> o.getStatus() == 1).select(o -> o.getUpdateAt().toLocalDate().minusMonths(2)).one().orElseThrow());
            assertEquals(day.plusYears(2), qb.from(Order.class).where(o -> o.getStatus() == 1).select(o -> o.getUpdateAt().toLocalDate().plusYears(2)).one().orElseThrow());
        }
    }

    @Test
    void refusedMethods() {
        // the numbering of the days of the week differs between databases
        for (org.junit.jupiter.api.function.Executable q : List.<org.junit.jupiter.api.function.Executable>of(
                () -> qb.from(Order.class).where(o -> o.getUpdateAt().getDayOfWeek() == java.time.DayOfWeek.MONDAY),
                () -> qb.from(Order.class).where(o -> o.getUpdateAt().getDayOfYear() == 1),
                () -> qb.from(Order.class).where(o -> o.getUpdateAt().toLocalTime().equals(java.time.LocalTime.NOON)),
                // Hibernate drops the time on Oracle
                () -> qb.from(Order.class).where(o -> o.getUpdateAt().plusMonths(1).isBefore(o.getUpdateAt())),
                () -> qb.from(Order.class).where(o -> o.getUpdateAt().minusYears(1).isBefore(o.getUpdateAt())),
                () -> qb.from(Order.class).where(o -> o.getUpdateAt().getNano() == 0))) {
            assertEquals("LQL-3008", assertThrows(LambdaQLException.class, q).code());
        }
    }

    @Test
    void sortAndSet() {
        assertEquals("select e0 from Order e0 order by month(e0.updateAt) desc nulls last, e0.id asc",
                qb.from(Order.class).orderBy(o -> By.desc(o.getUpdateAt().getMonthValue()).asc(o.getId())).toHql().hql());
        assertEquals(1, qb.update(Order.class).set(o -> o.setUpdateAt(o.getUpdateAt().plusDays(1))).where(o -> o.getStatus() == 1).execute());
        assertEquals(LocalDateTime.of(2026, 1, 12, 10, 30, 40), qb.from(Order.class).where(o -> o.getStatus() == 1).select(o -> o.getUpdateAt()).one().orElseThrow());
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
