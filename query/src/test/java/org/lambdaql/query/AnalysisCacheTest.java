package org.lambdaql.query;

import static org.lambdaql.query.By.*;

import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

/**
 * The analysis cache is shared by every {@link QueryBuilder} on one persistence unit: a new builder does not analyze
 * a lambda again.
 */
@SpringBootTest(classes = AnalysisCacheTest.Context.class)
@ActiveProfiles("test")
class AnalysisCacheTest {

    @Autowired
    private EntityManagerFactory emf;

    private static String hql(Queries qb, int min) {
        // the same lambda class every time this method runs
        return qb.from(Order.class).where(o -> o.getStatus() > min).orderBy(o -> desc(o.getPrice())).toHql().hql();
    }

    @Test
    void sharedAcrossBuilders() {
        String first = hql(new QueryBuilder(emf), 1);
        long before = QueryContext.ANALYSES.get();
        // a new builder per call (for example per request): the where and sort lambdas are not analyzed again
        for (int i = 0; i < 5; i++) assertEquals(first, hql(new QueryBuilder(emf), 1));
        assertEquals(before, QueryContext.ANALYSES.get());
    }

    /**
     * A transaction handle uses the analysis cache of the builder that opened it. Here the builder's factory is
     * Spring's proxy, and the local-mode handle's session reports the Hibernate session factory behind it: looked up
     * by that factory, the handle would analyze the lambda again.
     */
    @Test
    void handleSharesBuilderCache() {
        QueryBuilder qb = new QueryBuilder(emf);
        String first = hql(qb, 1);
        long before = QueryContext.ANALYSES.get();
        try (TxQueryBuilder tx = qb.begin()) {
            assertNotSame(emf, tx.entityManager().getEntityManagerFactory(), "the session reports another factory");
            assertEquals(first, hql(tx, 2));
            tx.commit();
        }
        assertEquals(before, QueryContext.ANALYSES.get());
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
