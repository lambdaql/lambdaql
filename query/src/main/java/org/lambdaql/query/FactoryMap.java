package org.lambdaql.query;

import jakarta.persistence.EntityManagerFactory;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * A small map from a persistence unit to a value, read on every query without a lock. It keeps its keys weakly, like
 * a {@link java.util.WeakHashMap}, and compares them the same way ({@code ==}, else the same {@code hashCode} and
 * {@code equals}). A null factory has no value: {@link #get} gives null for it, and {@link #put} refuses it
 * ({@code SortPolicy.register(null, p)} throws; the old {@code WeakHashMap} kept a value under the null key).
 * <p>
 * A program has few persistence units, so the entries are one array searched from the start. A write copies the array
 * and publishes the copy with compare-and-set; a read only loads the array. Nothing holds a monitor, so a virtual
 * thread is never pinned to its carrier here (a {@code synchronized} map pins it on JDK 21). A write drops the entries
 * whose factory was garbage collected, and so does a read that meets one.
 * <p>
 * Not public API.
 *
 * <p>Example: {@code FactoryMap<SortPolicy> map = new FactoryMap<>(); map.put(emf, policy); map.get(emf)} returns
 * {@code policy}.
 *
 * @param <V> the value type
 */
final class FactoryMap<V> {

    /**
     * One entry.
     *
     * @param key   the factory, held weakly
     * @param value the value
     * @param <V>   the value type
     */
    private record Entry<V>(WeakReference<EntityManagerFactory> key, V value) {

        /**
         * Whether this entry is for a factory.
         *
         * <p>Example: an entry made for {@code emf} matches {@code emf}, and no longer matches anything once
         * {@code emf} was garbage collected.
         *
         * @param factory the factory to look for
         * @return {@code true} when the entry's factory is {@code factory}
         */
        boolean matches(EntityManagerFactory factory) {
            EntityManagerFactory k = key.get();
            return k != null && (k == factory || (k.hashCode() == factory.hashCode() && factory.equals(k)));
        }
    }

    private static final Entry<?>[] EMPTY = new Entry<?>[0];

    private final AtomicReference<Entry<?>[]> entries = new AtomicReference<>(EMPTY);

    /**
     * Returns the value of a factory.
     *
     * <p>Example: after {@code put(emf, v)}, {@code get(emf)} is {@code v}; {@code get(other)} is null.
     *
     * @param factory the factory; null gives null
     * @return the value, or null when the factory has none
     */
    V get(EntityManagerFactory factory) {
        if (factory == null) return null;
        boolean collected = false;
        for (Entry<?> e : entries.get()) {
            if (e.matches(factory)) return value(e);
            if (e.key().get() == null) collected = true;
        }
        if (collected) purge();
        return null;
    }

    /**
     * Drops the entries whose factory was garbage collected, so their values (which may hold classes of an old class
     * loader) go too. Called by a read that met such an entry; a read that finds its factory first does not look.
     */
    private void purge() {
        while (true) {
            Entry<?>[] now = entries.get();
            List<Entry<?>> next = new ArrayList<>(now.length);
            for (Entry<?> e : now) {
                if (e.key().get() != null) next.add(e);
            }
            if (next.size() == now.length || entries.compareAndSet(now, next.isEmpty() ? EMPTY : next.toArray(EMPTY))) return;
        }
    }

    /**
     * Sets the value of a factory, replacing an earlier one.
     *
     * <p>Example: {@code put(emf, a); put(emf, b)} leaves {@code get(emf) == b}.
     *
     * @param factory the factory, not null
     * @param value   the value; null removes the factory's value
     * @throws NullPointerException if {@code factory} is null
     */
    void put(EntityManagerFactory factory, V value) {
        java.util.Objects.requireNonNull(factory, "factory");
        update(factory, value, f -> true);
    }

    /**
     * Removes the value of a factory. Nothing happens when the factory has none.
     *
     * <p>Example: after {@code put(emf, v); remove(emf)}, {@code get(emf)} is null.
     *
     * @param factory the factory
     */
    void remove(EntityManagerFactory factory) {
        if (factory == null) return;
        update(factory, null, f -> true);
    }

    /**
     * Returns the value of a factory, making and storing it first when there is none. When two threads make a value
     * for the same factory at once, both get the one that was stored first; the other is dropped.
     * <p>
     * Storing a new value also drops the entries of other factories that {@code keep} rejects, so a closed factory
     * whose value refers back to it (and so is never garbage collected) goes away when the next factory is added.
     *
     * <p>Example: {@code computeIfAbsent(emf, f -> new Shared(...), EntityManagerFactory::isOpen)} returns the same
     * {@code Shared} on every call for {@code emf}.
     *
     * @param factory the factory
     * @param make    makes the value; may run more than once when threads race
     * @param keep    whether the entry of another factory stays when a new value is stored
     * @return the stored value
     */
    V computeIfAbsent(EntityManagerFactory factory, Function<EntityManagerFactory, V> make,
                      Predicate<EntityManagerFactory> keep) {
        java.util.Objects.requireNonNull(factory, "factory");
        V found = get(factory);
        if (found != null) return found;
        V made = make.apply(factory);
        while (true) {
            Entry<?>[] now = entries.get();
            for (Entry<?> e : now) {
                if (e.matches(factory)) return value(e);
            }
            if (entries.compareAndSet(now, copy(now, factory, made, keep))) return made;
        }
    }

    /**
     * Sets or removes the value of a factory.
     *
     * @param factory the factory
     * @param value   the new value, or null to remove
     * @param keep    whether the entry of another factory stays
     */
    private void update(EntityManagerFactory factory, V value, Predicate<EntityManagerFactory> keep) {
        while (true) {
            Entry<?>[] now = entries.get();
            if (entries.compareAndSet(now, copy(now, factory, value, keep))) return;
        }
    }

    /**
     * Copies the entries without the factory's entry, without entries of collected factories and without entries
     * {@code keep} rejects, then adds the new entry.
     *
     * @param now     the current entries
     * @param factory the factory to set
     * @param value   its new value, or null for none
     * @param keep    whether the entry of another factory stays
     * @return the new entries
     */
    private static <V> Entry<?>[] copy(Entry<?>[] now, EntityManagerFactory factory, V value,
                                       Predicate<EntityManagerFactory> keep) {
        List<Entry<?>> next = new ArrayList<>(now.length + 1);
        for (Entry<?> e : now) {
            EntityManagerFactory k = e.key().get();
            if (k == null || e.matches(factory) || !keep.test(k)) continue;
            next.add(e);
        }
        if (value != null) next.add(new Entry<>(new WeakReference<>(factory), value));
        return next.isEmpty() ? EMPTY : next.toArray(EMPTY);
    }

    @SuppressWarnings("unchecked")
    private V value(Entry<?> e) {
        return (V) e.value();
    }
}
