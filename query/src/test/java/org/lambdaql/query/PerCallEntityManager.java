package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/**
 * Test helper: an {@link EntityManager} that sends every call to a new EntityManager, like a container's
 * transaction-scoped EntityManager used outside a transaction. Two calls never share a persistence context, so
 * {@code contains} is false for an entity that the query before returned (ROADMAP D87 6.3, the safety net).
 * The EntityManagers stay open until {@link #close()}, so a query object made by one call can still run.
 */
final class PerCallEntityManager implements AutoCloseable {

    private final List<EntityManager> opened = new ArrayList<>();
    private final EntityManager proxy;

    /**
     * Creates the helper.
     *
     * @param emf the factory that makes the EntityManager of each call
     */
    PerCallEntityManager(EntityManagerFactory emf) {
        this.proxy = (EntityManager) Proxy.newProxyInstance(EntityManager.class.getClassLoader(),
                new Class<?>[]{EntityManager.class}, (self, method, args) -> {
                    switch (method.getName()) {
                        case "equals":
                            return self == args[0];
                        case "hashCode":
                            return System.identityHashCode(self);
                        case "toString":
                            return "PerCallEntityManager";
                        case "close":
                            return null;
                        case "isOpen":
                            return true;
                        default:
                            break;
                    }
                    EntityManager em = emf.createEntityManager();
                    opened.add(em);
                    try {
                        return method.invoke(em, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    /**
     * The EntityManager to give to {@code new QueryBuilder(...)}.
     *
     * @return the proxy
     */
    EntityManager entityManager() {
        return proxy;
    }

    /** Closes every EntityManager that a call opened. */
    @Override
    public void close() {
        for (EntityManager em : opened) {
            if (em.isOpen()) em.close();
        }
        opened.clear();
    }
}
