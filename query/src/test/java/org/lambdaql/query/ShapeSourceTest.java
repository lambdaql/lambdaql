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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.lambdaql.query.By.asc;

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

    @Test
    void freshNodesAreNotMarked() {
        OrderedSelectQuery<Order> q = qb.from(Order.class).orderBy(o -> o.getPrice(), Direction.DESC);
        assertNull(q.sorts().get(0).lambda());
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
    void outsideSortIsNotMarked() {
        OrderedSelectQuery<Order> q = qb.from(Order.class).orderBy(SortSpec.ofPath(Order.class, "id", Direction.ASC));
        assertNull(q.sorts().get(0).lambda());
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
