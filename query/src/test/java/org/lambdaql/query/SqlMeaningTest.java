package org.lambdaql.query;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lambdaql.engine.render.HqlRenderer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.List;
import org.lambdaql.engine.render.RenderedQuery;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Entity values are compared with the SQL meaning (ROADMAP D48): a row whose value is NULL does not match = or <>,
 * and lambdaQL tells it at DEBUG (LQL-5009). The region markers are used by Javadoc snippet tags.
 */
@SpringBootTest(classes = SqlMeaningTest.Context.class)
@ActiveProfiles("test")
class SqlMeaningTest {

    @Autowired
    private EntityManagerFactory emf;

    private QueryBuilder qb;

    @BeforeEach
    void seed() {
        qb = new QueryBuilder(emf);
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            for (String e : List.of("Item", "Order", "Customer", "Coded")) em.createQuery("delete from " + e).executeUpdate();
            String[][] rows = {{"a", "a"}, {"a", "b"}, {null, "a"}, {null, null}, {"b", null}};
            for (String[] r : rows) {
                Order o = new Order();
                o.setDescription(r[0]);
                o.setCustName(r[1]);
                o.setActive(true);
                em.persist(o);
            }
            em.persist(new Coded("t", true));
            em.persist(new Coded("f", false));
            em.persist(new Coded("n", null));
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    private static List<String> pairs(List<Order> rows) {
        return rows.stream().map(o -> o.getDescription() + "/" + o.getCustName()).sorted().toList();
    }

    @Test
    void sqlMeaning() {
        ch.qos.logback.classic.Logger log = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(HqlRenderer.class);
        Level old = log.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        log.addAppender(appender);
        log.setLevel(Level.DEBUG);
        try {
            String text = "a";
            // @start region="sql-meaning"
            // two entity values: = and <> as in SQL; a row with a NULL on either side matches neither
            SelectQuery<Order> same = qb.from(Order.class).where(o -> Objects.equals(o.getDescription(), o.getCustName()));
            assertEquals("select e0 from Order e0 where e0.description = e0.custName", same.toHql().hql());
            assertEquals(List.of("a/a"), pairs(same.toList()));                    // null/null is not "equal" in SQL
            SelectQuery<Order> different = qb.from(Order.class).where(o -> !Objects.equals(o.getDescription(), o.getCustName()));
            assertEquals(List.of("a/b"), pairs(different.toList()));               // rows with a NULL are left out
            // an entity value and a value: a NULL column does not match <>
            SelectQuery<Order> notA = qb.from(Order.class).where(o -> !text.equals(o.getDescription()));
            assertEquals("select e0 from Order e0 where e0.description <> :p1", notA.toHql().hql());
            assertEquals(List.of("b/null"), pairs(notA.toList()));
            // to keep the NULL rows, say so in the lambda
            SelectQuery<Order> notAOrNull = qb.from(Order.class).where(o -> o.getDescription() == null || !text.equals(o.getDescription()));
            assertEquals(List.of("b/null", "null/a", "null/null"), pairs(notAOrNull.toList()));
            // a NULL Boolean is not false
            assertEquals(List.of("f"), qb.from(Coded.class).where(c -> !c.getVip()).toList().stream().map(Coded::getCode).toList());
            // @end
            assertTrue(appender.list.stream().anyMatch(e -> e.getFormattedMessage().startsWith("[LQL-5009]")), String.valueOf(appender.list));
            // javac's automatic unboxing (min.doubleValue(), same bytecode as writing it): treated as automatic, so a null
            // min is bound as NULL, no row, WARN when it runs
            Double min = null;
            String none = null;
            assertEquals("select e0 from Order e0 where e0.price > :p1", qb.from(Order.class).where(o -> o.getPrice() > min).toHql().hql());
            assertEquals(List.of(), qb.from(Order.class).where(o -> o.getPrice() > min).toList());
            // the null came through automatic unboxing: LQL-4045 at DEBUG, not WARN
            assertTrue(appender.list.stream().anyMatch(e -> e.getLevel() == Level.DEBUG && e.getFormattedMessage().startsWith("[LQL-4045]")
                    && e.getFormattedMessage().contains("> :p")), String.valueOf(appender.list));
            // an unboxing to another primitive (Double.intValue()) is written by hand: it runs in Java and throws (LQL-4012)
            assertEquals("LQL-4012", org.junit.jupiter.api.Assertions.assertThrows(org.lambdaql.LambdaQLException.class,
                    () -> qb.from(Order.class).where(o -> o.getPrice() > min.intValue()).toHql()).code());
            // p.equals(column) is a comparison like column.equals(p): a null p is bound as NULL, no row, WARN (no exception)
            assertEquals("select e0 from Order e0 where e0.description = :p1",
                    qb.from(Order.class).where(o -> none.equals(o.getDescription())).toHql().hql());
            assertEquals(List.of(), qb.from(Order.class).where(o -> none.equals(o.getDescription())).toList());
            // a comparison with a null value (no Java method on it): bound as NULL, no row, WARN when it runs
            String d = null;
            assertEquals(List.of(), qb.from(Order.class).where(o -> Objects.equals(o.getDescription(), d)).toList());
            // a plain comparison with a null captured value: LQL-4045 at WARN
            assertTrue(appender.list.stream().anyMatch(e -> e.getLevel() == Level.WARN && e.getFormattedMessage().startsWith("[LQL-4045]")),
                    String.valueOf(appender.list));
        } finally {
            log.setLevel(old);
            log.detachAppender(appender);
        }
    }

    @Test
    void wholeNumberColumn() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("update Order o set o.cnt = 2 where o.description = 'a'").executeUpdate();
            em.createQuery("update Order o set o.cnt = 3 where o.description = 'b'").executeUpdate();
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
        // @start region="whole-number"
        // cnt is an integer column: the rows are the same as the database gives for 2.5
        RenderedQuery literal = qb.from(Order.class).where(o -> o.getCnt() >= 2.5).toHql();
        assertEquals("select e0 from Order e0 where e0.cnt >= 2.5", literal.hql());

        double half = 2.5;
        RenderedQuery captured = qb.from(Order.class).where(o -> o.getCnt() >= half).toHql();
        assertEquals("select e0 from Order e0 where e0.cnt >= :p1", captured.hql());
        assertEquals(Map.of("p1", 3), captured.parameters());          // cnt >= 2.5 is cnt >= 3
        // @end
        // an IN list: an element that is not a whole number can never match, so it is left out
        List<Double> values = List.of(2.5, 3.0);
        RenderedQuery in = qb.from(Order.class).where(o -> values.contains(o.getCnt().doubleValue())).toHql();
        assertEquals("select e0 from Order e0 where e0.cnt in (:p1)", in.hql());
        assertEquals(Map.of("p1", List.of(3)), in.parameters());
        assertEquals(List.of(3), qb.from(Order.class).where(o -> o.getCnt() >= half).select(o -> o.getCnt()).toList());
        assertEquals(List.of(3), qb.from(Order.class).where(o -> o.getCnt() > half).select(o -> o.getCnt()).toList());
        assertEquals(List.of(), qb.from(Order.class).where(o -> o.getCnt() == half).toList());
        assertEquals(List.of(3), qb.from(Order.class).where(o -> o.getCnt() >= 2.5).select(o -> o.getCnt()).toList());
        assertEquals(List.of(2, 2, 3), qb.from(Order.class).where(o -> o.getCnt() < 3.5).select(o -> o.getCnt()).toList()
                .stream().sorted().toList());
        assertEquals(List.of(3), qb.from(Order.class).where(o -> values.contains(o.getCnt().doubleValue())).select(o -> o.getCnt()).toList());
        // a value out of the column range is compared as written too
        double huge = 1e20;
        assertEquals(List.of(), qb.from(Order.class).where(o -> o.getCnt() >= huge).toList());
    }

    @Test
    void roundedForEveryOperator() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("update Order o set o.cnt = 2 where o.description = 'a'").executeUpdate();
            em.createQuery("update Order o set o.cnt = 3 where o.description = 'b'").executeUpdate();
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
        // each operator is rounded so that the rows stay the same as the database gives for the value itself (D80)
        double half = 2.5, minus = -2.5, huge = 1e20;
        java.util.function.Function<SelectQuery<Order>, List<Integer>> rows =
                q -> q.select(o -> o.getCnt()).toList().stream().filter(Objects::nonNull).sorted().toList();
        assertEquals("select e0 from Order e0 where e0.cnt > :p1", qb.from(Order.class).where(o -> o.getCnt() > half).toHql().hql());
        assertEquals(Map.of("p1", 2), qb.from(Order.class).where(o -> o.getCnt() > half).toHql().parameters());
        assertEquals(Map.of("p1", 3), qb.from(Order.class).where(o -> o.getCnt() < half).toHql().parameters());
        assertEquals(Map.of("p1", 2), qb.from(Order.class).where(o -> o.getCnt() <= half).toHql().parameters());
        // the value first: half < cnt is cnt > 2
        assertEquals("select e0 from Order e0 where e0.cnt > :p1", qb.from(Order.class).where(o -> half < o.getCnt()).toHql().hql());
        assertEquals(Map.of("p1", 2), qb.from(Order.class).where(o -> half < o.getCnt()).toHql().parameters());
        // a negative value: -2.5 rounds up to -2 for >=, down to -3 for >
        assertEquals(Map.of("p1", -2), qb.from(Order.class).where(o -> o.getCnt() >= minus).toHql().parameters());
        assertEquals(Map.of("p1", -3), qb.from(Order.class).where(o -> o.getCnt() > minus).toHql().parameters());
        // = never matches, <> matches every value; out of the int range the comparison is already decided
        assertEquals("select e0 from Order e0 where 1=0", qb.from(Order.class).where(o -> o.getCnt() == half).toHql().hql());
        assertEquals("select e0 from Order e0 where e0.cnt is not null", qb.from(Order.class).where(o -> o.getCnt() != half).toHql().hql());
        assertEquals("select e0 from Order e0 where 1=0", qb.from(Order.class).where(o -> o.getCnt() >= huge).toHql().hql());
        assertEquals("select e0 from Order e0 where e0.cnt is not null", qb.from(Order.class).where(o -> o.getCnt() < huge).toHql().hql());
        // the rows match the comparison with the value itself
        assertEquals(List.of(3), rows.apply(qb.from(Order.class).where(o -> o.getCnt() > half)));
        assertEquals(List.of(2, 2), rows.apply(qb.from(Order.class).where(o -> o.getCnt() < half)));
        assertEquals(List.of(2, 2), rows.apply(qb.from(Order.class).where(o -> o.getCnt() <= half)));
        assertEquals(List.of(2, 2, 3), rows.apply(qb.from(Order.class).where(o -> o.getCnt() != half)));
        assertEquals(List.of(2, 2, 3), rows.apply(qb.from(Order.class).where(o -> o.getCnt() < huge)));
        assertEquals(List.of(2, 2, 3), rows.apply(qb.from(Order.class).where(o -> o.getCnt() >= minus)));
        // NOT IN with only impossible elements: every row with a value
        List<Double> none = List.of(2.5);
        assertEquals("select e0 from Order e0 where e0.cnt is not null",
                qb.from(Order.class).where(o -> !none.contains(o.getCnt().doubleValue())).toHql().hql());
    }

    @Test
    void decimalParameterRejected() {
        // Hibernate 6.6 (Spring Boot 3) accepts the value when the BigDecimal type is given
        assumeTrue(org.hibernate.Version.getVersionString().startsWith("7."));
        EntityManager em = emf.createEntityManager();
        try {
            // plain Hibernate 7: a decimal for a parameter compared with an integer column is rejected,
            // also when the BigDecimal type is given (that is why lambdaQL binds a rounded whole number)
            String hql = "select o from Order o where o.cnt >= :p";
            assertThrows(org.hibernate.query.QueryArgumentException.class,
                    () -> em.createQuery(hql, Order.class).setParameter("p", new BigDecimal("2.5")));
            assertThrows(org.hibernate.query.QueryArgumentException.class,
                    () -> em.createQuery(hql, Order.class).unwrap(org.hibernate.query.Query.class)
                            .setParameter("p", new BigDecimal("2.5"), BigDecimal.class));
        } finally {
            em.close();
        }
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
