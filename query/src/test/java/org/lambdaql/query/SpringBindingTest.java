package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Spring binding detection (ROADMAP D88): {@code SpringBinding.bound(em)} is false only for a Spring shared
 * EntityManager proxy that has no EntityManager bound to the current thread.
 */
@SpringBootTest(classes = SpringBindingTest.Context.class)
@ActiveProfiles("test")
class SpringBindingTest {

    @Autowired
    private EntityManagerFactory emf;

    @Autowired
    private PlatformTransactionManager txManager;

    @Test
    void plainEntityManagerIsBound() {
        EntityManager em = emf.createEntityManager();
        try {
            assertTrue(SpringBinding.bound(em));
        } finally {
            em.close();
        }
    }

    @Test
    void sharedOutsideTransactionIsNotBound() {
        EntityManager shared = SharedEntityManagerCreator.createSharedEntityManager(emf);
        assertFalse(SpringBinding.bound(shared));
    }

    @Test
    void onlySharedProxyIsAnsweredWithoutAsking() {
        // the shared proxy with nothing bound is answered from the thread state, without the exception of the proxy
        assertTrue(SpringBinding.sharedProxy(SharedEntityManagerCreator.createSharedEntityManager(emf)));
        // an EntityManager made by a Spring factory is a proxy too, but it has its own target
        EntityManager em = emf.createEntityManager();
        try {
            assertFalse(SpringBinding.sharedProxy(em));
        } finally {
            em.close();
        }
    }

    @Test
    void sharedWithAnotherResourceIsNotBound() {
        // a resource of another key (a JDBC transaction, for example) is not an EntityManager of this factory
        EntityManager shared = SharedEntityManagerCreator.createSharedEntityManager(emf);
        Object key = new Object();
        TransactionSynchronizationManager.bindResource(key, "other");
        try {
            assertFalse(SpringBinding.bound(shared));
        } finally {
            TransactionSynchronizationManager.unbindResource(key);
        }
    }

    @Test
    void sharedInsideTransactionIsBound() {
        EntityManager shared = SharedEntityManagerCreator.createSharedEntityManager(emf);
        Boolean bound = new TransactionTemplate(txManager).execute(status -> SpringBinding.bound(shared));
        assertTrue(bound);
    }

    @Test
    void sharedWithOpenInViewIsBound() {
        EntityManager shared = SharedEntityManagerCreator.createSharedEntityManager(emf);
        EntityManager em = emf.createEntityManager();
        TransactionSynchronizationManager.bindResource(emf, new EntityManagerHolder(em));
        try {
            assertTrue(SpringBinding.bound(shared));
        } finally {
            TransactionSynchronizationManager.unbindResource(emf);
            em.close();
        }
        assertFalse(SpringBinding.bound(shared));
    }

    @Test
    void sharedInSupportsIsBound() {
        EntityManager shared = SharedEntityManagerCreator.createSharedEntityManager(emf);
        TransactionTemplate supports = new TransactionTemplate(txManager);
        supports.setPropagationBehavior(TransactionDefinition.PROPAGATION_SUPPORTS);
        Boolean bound = supports.execute(status -> SpringBinding.bound(shared));
        assertTrue(bound);
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
