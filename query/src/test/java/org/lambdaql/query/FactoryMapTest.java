package org.lambdaql.query;

import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tests for the lock-free map of persistence units behind {@link SortPolicy}, {@link SargablePolicy} and the shared
 * analysis state (ROADMAP E12).
 */
class FactoryMapTest {

    /** A factory stand-in; only {@code isOpen} answers, from {@code open}. */
    private static EntityManagerFactory factory(AtomicBoolean open) {
        return (EntityManagerFactory) Proxy.newProxyInstance(FactoryMapTest.class.getClassLoader(),
                new Class<?>[]{EntityManagerFactory.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "isOpen" -> open.get();
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "factory";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    void putReplacesAndRemoveClears() {
        FactoryMap<String> map = new FactoryMap<>();
        EntityManagerFactory a = factory(new AtomicBoolean(true));
        EntityManagerFactory b = factory(new AtomicBoolean(true));
        map.put(a, "a1");
        map.put(b, "b1");
        map.put(a, "a2");
        assertEquals("a2", map.get(a));
        assertEquals("b1", map.get(b));
        map.remove(a);
        assertNull(map.get(a));
        assertEquals("b1", map.get(b));
        map.remove(a);
        assertEquals("b1", map.get(b));
    }

    @Test
    void nullFactoryHasNoValue() {
        FactoryMap<String> map = new FactoryMap<>();
        map.put(factory(new AtomicBoolean(true)), "a");
        assertNull(map.get(null));
        map.remove(null);
        assertThrows(NullPointerException.class, () -> map.put(null, "b"));
    }

    @Test
    void equalFactoryWithAnotherHashDoesNotMatch() {
        FactoryMap<String> map = new FactoryMap<>();
        EntityManagerFactory a = factory(new AtomicBoolean(true));
        // a wrapper that says it equals every factory, with its own hash code
        EntityManagerFactory loose = (EntityManagerFactory) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{EntityManagerFactory.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "equals" -> true;
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        map.put(a, "a");
        assertNull(map.get(loose));
    }

    @Test
    void computeIfAbsentMakesOnceAndDropsRejectedFactories() {
        FactoryMap<Object> map = new FactoryMap<>();
        AtomicBoolean aOpen = new AtomicBoolean(true);
        EntityManagerFactory a = factory(aOpen);
        EntityManagerFactory b = factory(new AtomicBoolean(true));
        AtomicInteger made = new AtomicInteger();
        Object first = map.computeIfAbsent(a, f -> new Object[]{made.incrementAndGet()}, EntityManagerFactory::isOpen);
        assertSame(first, map.computeIfAbsent(a, f -> new Object[]{made.incrementAndGet()}, EntityManagerFactory::isOpen));
        assertEquals(1, made.get());

        aOpen.set(false);
        map.computeIfAbsent(b, f -> new Object(), EntityManagerFactory::isOpen);
        assertNull(map.get(a), "adding a factory drops the entry of a closed one");
    }

    @Test
    void racingThreadsGetOneValue() throws Exception {
        FactoryMap<Object> map = new FactoryMap<>();
        EntityManagerFactory a = factory(new AtomicBoolean(true));
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Object>> got = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 64; i++) {
                got.add(pool.submit(() -> {
                    start.await();
                    return map.computeIfAbsent(a, f -> new Object(), f -> true);
                }));
            }
            start.countDown();
            Object stored = map.computeIfAbsent(a, f -> new Object(), f -> true);
            for (Future<Object> f : got) assertSame(stored, f.get());
        }
    }
}
