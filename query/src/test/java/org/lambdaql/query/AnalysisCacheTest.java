package org.lambdaql.query;

import static org.lambdaql.query.By.*;

import jakarta.persistence.Basic;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    /** An entity property read through an interface, so one generic lambda can query several entities. */
    interface Labeled {
        String getLabel();
    }

    /** {@code label} is required: {@code label == null} is always false here. */
    @Entity
    @Table(name = "cache_label_required")
    static class LabelRequired implements Labeled {
        @Id
        private int id;
        @Basic(optional = false)
        private String label;

        @Override
        public String getLabel() {
            return label;
        }
    }

    /** {@code label} can be NULL. */
    @Entity
    @Table(name = "cache_label_optional")
    static class LabelOptional implements Labeled {
        @Id
        private int id;
        private String label;

        @Override
        public String getLabel() {
            return label;
        }
    }

    private static <T extends Labeled> String unlabeled(Queries qb, Class<T> type) {
        // one lambda class for every entity type this generic helper is called with
        return qb.from(type).where(e -> e.getLabel() == null).toHql().hql();
    }

    /**
     * The analysis depends on the entity types of the lambda parameters, not only on the lambda class: the same
     * generic lambda on another entity is analyzed again. Before the fix the result for {@link LabelRequired} (where
     * {@code label is null} folds to false) was reused for {@link LabelOptional}, which then found no rows.
     */
    @Test
    void cachedPerEntityType() {
        QueryBuilder qb = new QueryBuilder(emf);
        String required = unlabeled(qb, LabelRequired.class);
        String optional = unlabeled(qb, LabelOptional.class);
        assertFalse(required.contains("is null"), required);
        assertTrue(optional.contains("is null"), optional);
        // each entity type is still analyzed once
        long before = QueryContext.ANALYSES.get();
        assertEquals(required, unlabeled(qb, LabelRequired.class));
        assertEquals(optional, unlabeled(qb, LabelOptional.class));
        assertEquals(before, QueryContext.ANALYSES.get());
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
