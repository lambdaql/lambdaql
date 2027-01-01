package org.lambdaql.query;

import org.lambdaql.engine.ir.FetchPath;
import org.lambdaql.i18n.LqlMessage;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.SequencedSet;

/**
 * The association paths that one query fetches (ROADMAP D87), from {@code fetch(path)} calls. One object is shared by
 * the steps of a query ({@code where}, {@code orderBy}, {@code limit}, {@code select}, {@code groupBy}), like
 * {@link QueryHints}, so a path given at any step is used when the query runs.
 * <ul>
 *   <li>A path given again is kept once.</li>
 *   <li>For a collection path, its to-one part is fetched too: {@code o.getCustomer().getOrders()} also adds
 *       {@code o.getCustomer()} to {@link #toOne()}.</li>
 * </ul>
 *
 * <p>Example: after {@code fetch(o -> o.getCustomer().getOrders())}, {@link #toOne()} is {@code [root0.customer]} and
 * {@link #collections()} is {@code [root0.customer.orders]}.
 */
final class FetchPlan {

    /** The to-one paths; null until the first one is added (most queries fetch nothing). */
    private SequencedSet<FetchPath> toOne;
    /** The collection paths; null until the first one is added. */
    private SequencedSet<FetchPath> collections;

    /**
     * Adds a path. For a collection path, each to-one part before the collection is added to {@link #toOne()} too.
     *
     * @param path the analyzed path
     * @throws NullPointerException if {@code path} is null
     */
    void add(FetchPath path) {
        Objects.requireNonNull(path, "path");
        if (toOne == null) toOne = new LinkedHashSet<>();
        if (!path.collection()) {
            toOne.add(path);
            return;
        }
        for (int i = 1; i < path.names().size(); i++) {
            toOne.add(new FetchPath(path.root(), path.names().subList(0, i), false));
        }
        if (collections == null) collections = new LinkedHashSet<>();
        collections.add(path);
    }

    /**
     * The to-one paths, in the order they were first given. They are fetched by the main query.
     *
     * @return the to-one paths
     */
    List<FetchPath> toOne() {
        return toOne == null ? List.of() : List.copyOf(toOne);
    }

    /**
     * The collection paths, in the order they were first given. They are read with their own queries.
     *
     * @return the collection paths
     */
    List<FetchPath> collections() {
        return collections == null ? List.of() : List.copyOf(collections);
    }

    /**
     * Checks that every path starts at the main entity, for a result that has only the main entity (D87 5.3): the
     * entities of {@code toList()}, {@code first()} and the other entity results, also of an explicit join query. A path
     * from a joined entity ({@code (o, c) -> c.getOrders()}) has no entity in that result to fill.
     *
     * <p>Example: after {@code join(Customer.class, ...).fetch((o, c) -> c.getOrders())}, {@code toList()} calls this
     * and it throws with {@code Customer.orders} and parameter 2.
     *
     * @param roots the entity class of each entity parameter of the query (the main entity first), for the message
     * @throws org.lambdaql.exception.TranslationException if a path starts at a joined entity ({@code LQL-3075})
     */
    void requireMainEntity(List<Class<?>> roots) {
        for (FetchPath path : paths()) {
            if (path.root() != 0) throw noTarget(path, roots);
        }
    }

    /**
     * All paths: the to-one paths, then the collection paths.
     *
     * @return the paths in that order
     */
    List<FetchPath> paths() {
        List<FetchPath> all = new java.util.ArrayList<>(toOne());
        all.addAll(collections());
        return all;
    }

    /**
     * The "no target" exception for a path (D87 5.3), with the path written from its entity class and the position of
     * the lambda parameter it starts at, so the user can find the {@code fetch} call.
     *
     * <p>Example: {@code FetchPath(1, [orders], true)} in a query of {@code Order} joined with {@code Customer} gives
     * the path {@code Customer.orders} from entity parameter 2.
     *
     * @param path  the path that has no target
     * @param roots the entity class of each entity parameter of the query
     * @return the exception {@code LQL-3075}
     */
    static RuntimeException noTarget(FetchPath path, List<Class<?>> roots) {
        return LqlMessage.FETCH_NO_TARGET.exception(text(path, roots), path.root() + 1);
    }

    /**
     * The exception for a fetch in a query with {@code groupBy} (D87 5.3): a group result holds no entity (D70), so the
     * advice is to remove the fetch, not to select an entity.
     *
     * <p>Example: {@code fetch(o -> o.getCustomer()).groupBy(o -> o.getStatus())} gives {@code LQL-3076} with
     * {@code Order.customer}.
     *
     * @param path  the first path of the plan
     * @param roots the entity class of each entity parameter of the query
     * @return the exception {@code LQL-3076}
     */
    static RuntimeException onGroups(FetchPath path, List<Class<?>> roots) {
        return LqlMessage.FETCH_ON_GROUPS.exception(text(path, roots));
    }

    /**
     * Writes a path from its entity class, for messages.
     *
     * <p>Example: {@code FetchPath(1, [orders], true)} with the roots {@code [Order, Customer]} gives
     * {@code Customer.orders}.
     *
     * @param path  the path
     * @param roots the entity class of each entity parameter of the query
     * @return the entity name and the property names joined with dots
     */
    private static String text(FetchPath path, List<Class<?>> roots) {
        String from = path.root() < roots.size() ? roots.get(path.root()).getSimpleName() : "root" + path.root();
        return from + "." + String.join(".", path.names());
    }

    /**
     * Makes a new plan with the same paths. A join query starts from a copy of the plan of the query before it: the
     * join adds entity parameters, so a path that starts at a joined entity must not go back to the query before.
     *
     * <p>Example: after {@code q.join(Customer.class, ...).fetch((o, c) -> c.getOrders())}, the plan of {@code q} still
     * has only its own paths.
     *
     * @return the copy
     */
    FetchPlan copy() {
        FetchPlan copy = new FetchPlan();
        if (toOne != null) copy.toOne = new LinkedHashSet<>(toOne);
        if (collections != null) copy.collections = new LinkedHashSet<>(collections);
        return copy;
    }

    /**
     * Checks if no path was given.
     *
     * @return {@code true} if the query fetches nothing
     */
    boolean isEmpty() {
        return toOne == null && collections == null;     // a path added is never removed
    }
}
