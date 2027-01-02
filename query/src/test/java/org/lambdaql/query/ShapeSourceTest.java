package org.lambdaql.query;

import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lambdaql.Agg;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lambdaql.query.By.asc;
import static org.lambdaql.query.By.sort;

/**
 * Which inputs of a query carry the class of their lambda. The shape cache stores a query only when every input
 * has it: a marked input holds the cached analysis object, so it is the same object on every call.
 */
@SpringBootTest(classes = ShapeSourceTest.Context.class)
@ActiveProfiles("test")
class ShapeSourceTest {

    @Autowired
    private EntityManagerFactory emf;

    private QueryBuilder qb;

    @BeforeEach
    void builder() {
        qb = new QueryBuilder(emf);
    }

    @Test
    void lambdaConditionsAreMarked() {
        double min = 100;
        SelectQuery<Order> q = qb.from(Order.class).where(o -> o.getPrice() > min);
        assertNotNull(q.wheres().get(0).lambda());
    }

    private SelectQuery<Order> cheaper(double max) {
        return qb.from(Order.class).where(o -> o.getPrice() < max);
    }

    private OrderedSelectQuery<Order> sorted(Direction dir) {
        return qb.from(Order.class).orderBy(o -> sort(o.getPrice(), dir));
    }

    private ValueQuery<Long> grouped(long atLeast) {
        return qb.from(Order.class)
                .groupBy(o -> o.getStatus())
                .having(o -> Agg.count() >= atLeast)
                .select(o -> Agg.count());
    }

    @Test
    void twoBuildsShareTheirAnalysis() {
        // the shape key compares the analysed nodes by identity, so a second build of the same code must give the same
        // objects; only the captured values differ
        SelectQuery<Order> a = cheaper(100);
        SelectQuery<Order> b = cheaper(200);
        assertSame(a.wheres().get(0).pred(), b.wheres().get(0).pred());
        assertSame(a.wheres().get(0).lambda(), b.wheres().get(0).lambda());
        assertNotSame(a.wheres().get(0).captured(), b.wheres().get(0).captured());
        assertSame(sorted(Direction.ASC).sorts().get(0).items(), sorted(Direction.DESC).sorts().get(0).items());
        ValueQuery<Long> c = grouped(1);
        ValueQuery<Long> d = grouped(2);
        assertSame(c.select().exprs(), d.select().exprs());
        assertSame(c.groupBy().exprs(), d.groupBy().exprs());
        assertSame(c.havings().get(0).pred(), d.havings().get(0).pred());
        assertNotSame(c.havings().get(0).captured(), d.havings().get(0).captured());
    }

    private OrderedSelectQuery<Order> byPrice(Direction direction) {
        return qb.from(Order.class).orderBy(o -> o.getPrice(), direction);
    }

    @Test
    void keyWithDirectionIsKeptPerDirection() {
        OrderedSelectQuery<Order> a = byPrice(Direction.DESC);
        OrderedSelectQuery<Order> b = byPrice(Direction.DESC);
        OrderedSelectQuery<Order> asc = byPrice(Direction.ASC);
        assertNotNull(a.sorts().get(0).lambda());
        // the same lambda and direction give the same keys; another direction gives other keys
        assertSame(a.sorts().get(0).items(), b.sorts().get(0).items());
        assertNotSame(a.sorts().get(0).items(), asc.sorts().get(0).items());
    }

    @Test
    void sortLambdasAreMarkedAlsoWhenReversed() {
        SortSpec<Order> spec = SortSpec.of(Order.class, o -> asc(o.getPrice()));
        OrderedSelectQuery<Order> q = qb.from(Order.class).orderBy(spec.reversed());
        Class<?> lambda = q.sorts().get(0).lambda();
        assertNotNull(lambda);
        assertEquals(lambda, q.sorts().get(0).reverse().lambda());
    }

    @Test
    void selectAndGroupKeysAreMarked() {
        ValueQuery<Long> q = qb.from(Order.class)
                .groupBy(o -> o.getStatus())
                .having(o -> Agg.count() > 1)
                .select(o -> Agg.count());
        assertNotNull(q.select().lambda());
        assertNotNull(q.groupBy().lambda());
        assertNotNull(q.havings().get(0).lambda());
    }

    @Test
    void joinInputsAreMarked() {
        ValueQuery<Long> q = qb.from(Order.class)
                .join(Customer.class, (o, c) -> o.getCustomer().getId() == c.getId())
                .groupBy((o, c) -> c.getName())
                .having((o, c) -> Agg.count() > 1)
                .select((o, c) -> Agg.count());
        assertNotNull(q.joins().get(0).on().lambda());
        assertNotNull(q.select().lambda());
        assertNotNull(q.groupBy().lambda());
        assertNotNull(q.havings().get(0).lambda());
    }

    @Test
    void outsideSortIsKept() {
        OrderedSelectQuery<Order> q = qb.from(Order.class).orderBy(SortSpec.ofPath(Order.class, "id", Direction.ASC));
        OrderedSelectQuery<Order> again = qb.from(Order.class).orderBy(SortSpec.ofPath(Order.class, "id", Direction.ASC));
        OrderedSelectQuery<Order> desc = qb.from(Order.class).orderBy(SortSpec.ofPath(Order.class, "id", Direction.DESC));
        // no lambda stands for an outside sort, but its keys are the same objects on every call with the same sort
        assertTrue(q.sorts().get(0).isKept());
        assertSame(q.sorts().get(0).items(), again.sorts().get(0).items());
        assertNotSame(q.sorts().get(0).items(), desc.sorts().get(0).items());
    }

    @Test
    void derivedTableSelectIsNotMarked() {
        ValueQuery<PriceRow> rows = qb.from(Order.class).select(o -> new PriceRow(o.getPrice()));
        assertNotNull(rows.select().lambda());
        // a derived table is written again on every call, so no input of its outer query is marked
        assertNull(qb.from(rows).select(r -> r.price()).select().lambda());
    }

    record PriceRow(double price) {
    }

    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
