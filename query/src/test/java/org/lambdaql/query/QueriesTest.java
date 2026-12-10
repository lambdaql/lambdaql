package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The common interface {@link Queries} (ROADMAP D88): a helper that takes {@code Queries} accepts the
 * {@link QueryBuilder}, and later the transaction handle, with the same code.
 */
@SpringBootTest(classes = QueriesTest.Context.class)
@ActiveProfiles("test")
class QueriesTest {

    @Autowired
    private EntityManagerFactory emf;

    // @start region="helper"
    /** A helper written against the interface, not against a concrete builder. */
    static long activeCount(Queries q) {
        return q.from(Order.class).where(o -> o.isActive()).count();
    }
    // @end

    @Test
    void helperAcceptsQueries() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("delete from Order").executeUpdate();
            for (boolean active : new boolean[]{true, true, false}) {
                Order o = new Order();
                o.setPrice(10.0);
                o.setStatus((short) 1);
                o.setActive(active);
                em.persist(o);
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }

        assertEquals(2, activeCount(new QueryBuilder(emf)));
    }

    /** Minimal Spring context: H2 from application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
