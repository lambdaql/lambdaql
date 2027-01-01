package org.lambdaql.query;

import jakarta.persistence.EntityManager;

/**
 * Tells whether an EntityManager keeps one persistence context for the current call (ROADMAP D88).
 * A Spring shared EntityManager (the proxy from {@code SharedEntityManagerCreator}) opens a new EntityManager for every
 * call when no transaction or open-in-view EntityManager is bound to the thread. Such a proxy is "not bound": two calls
 * on it do not share entities, and a stream read from it has no EntityManager to stay open on.
 *
 * <p>The core jar has no Spring dependency (ROADMAP D34). Spring ORM is {@code compileOnly}, and every Spring type is
 * named only inside the nested class {@code Probe}. The JVM loads {@code Probe} only after the class check says that
 * Spring ORM is on the class path, so an application without Spring never meets a missing class.
 *
 * <p>Example: with a Spring shared EntityManager {@code shared}, {@code SpringBinding.bound(shared)} is false outside a
 * transaction and true inside {@code TransactionTemplate.execute(...)}. With an EntityManager from
 * {@code emf.createEntityManager()}, it is always true.
 */
final class SpringBinding {

    /** True if Spring ORM's {@code EntityManagerProxy} is on the class path. */
    static final boolean PRESENT = classPresent("org.springframework.orm.jpa.EntityManagerProxy");

    private SpringBinding() {
    }

    /**
     * Checks whether the EntityManager keeps one persistence context for the current call.
     *
     * @param em the EntityManager the query builder uses
     * @return true if {@code em} is not a Spring shared EntityManager proxy, or if the proxy has an EntityManager bound
     *         to the current thread (transaction, open-in-view, or a {@code SUPPORTS} scope); false if it is a proxy
     *         with nothing bound; always true when Spring ORM is not on the class path
     */
    static boolean bound(EntityManager em) {
        if (!PRESENT) return true;
        return Probe.bound(em);
    }

    /**
     * Whether {@code em} is a Spring shared EntityManager proxy, for which {@link #bound} answers "nothing bound" without
     * asking the proxy. Test hook. Not public API.
     *
     * @param em an EntityManager
     * @return true for a proxy of {@code SharedEntityManagerCreator}; false otherwise and when Spring ORM is absent
     */
    static boolean sharedProxy(EntityManager em) {
        return PRESENT && Probe.shared(em);
    }

    private static boolean classPresent(String name) {
        try {
            Class.forName(name, false, SpringBinding.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    /** The only place that names Spring types. Loaded only when {@link #PRESENT} is true. */
    private static final class Probe {

        /** The invocation handler of Spring's shared EntityManager proxy (the same name in Spring 6 and 7). */
        private static final String SHARED_HANDLER =
                "org.springframework.orm.jpa.SharedEntityManagerCreator$SharedEntityManagerInvocationHandler";

        /** Whether {@code em} is a shared EntityManager proxy of Spring ({@code SharedEntityManagerCreator}). */
        private static boolean shared(EntityManager em) {
            return java.lang.reflect.Proxy.isProxyClass(em.getClass())
                    && java.lang.reflect.Proxy.getInvocationHandler(em).getClass().getName().equals(SHARED_HANDLER);
        }

        static boolean bound(EntityManager em) {
            if (!(em instanceof org.springframework.orm.jpa.EntityManagerProxy proxy)) return true;
            // a shared proxy with nothing bound and no synchronization finds no EntityManager
            // (EntityManagerFactoryUtils.doGetTransactionalEntityManager gives null), and would throw an exception with
            // a stack trace; answer without it. Other proxies (an EntityManager made by a Spring factory) have a target.
            if (shared(em)
                    && !org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()
                    && org.springframework.transaction.support.TransactionSynchronizationManager.getResourceMap().isEmpty()) {
                return false;
            }
            try {
                proxy.getTargetEntityManager();
                return true;
            } catch (IllegalStateException none) {
                return false;
            }
        }
    }
}
