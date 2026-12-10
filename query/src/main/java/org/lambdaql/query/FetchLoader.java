package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.lambdaql.engine.ir.FetchPath;
import org.lambdaql.engine.render.HqlRenderer;
import org.lambdaql.engine.sem.EntityModel;
import org.lambdaql.i18n.LqlMessage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads a fetched collection with its own queries after the main query (ROADMAP D87 6.2).
 * <ol>
 *   <li>The owners of the collection are taken from the rows: the row itself for a collection of the entity, or the
 *       object at the end of the to-one part of the path ({@code o.getCustomer()} for
 *       {@code o.getCustomer().getOrders()}). The main query fetched that to-one part, so it is already loaded. Null
 *       owners are skipped, and an owner on many rows is used once (by identity).</li>
 *   <li>{@code select x from Owner x left join fetch x.collection where x in :owners} runs for at most {@link #CHUNK}
 *       owners at a time (Oracle allows 1000 values in an IN list, SQL Server 2100 parameters).</li>
 *   <li>The result is not used: Hibernate fills the collection of each owner that is already in the persistence
 *       context. Only one collection is joined per query, so its elements are not repeated (a {@code join fetch} of a
 *       list in the main query repeats them as soon as an owner is on two rows, measured).</li>
 * </ol>
 * The owner query must run in the persistence context of the main query; {@link QueryContext} chooses the
 * EntityManager.
 *
 * <p>Every kind of collection is read this way. {@code @OneToMany} and {@code @ElementCollection} lists and maps of
 * values are tested; {@code @ManyToMany}, {@code @ElementCollection} sets and maps of entities use the same query but
 * are not tested. A fetch join of a value collection is valid
 * HQL, and with one collection per query nothing is repeated, so these need no separate rule.
 *
 * <p>The hints of the query ({@code readOnly()}, {@code fetchSize(n)}, {@code hint(...)}) go to the owner queries too, so
 * the elements of a read-only query are read-only. These hints are not passed on (the old {@code javax.persistence}
 * names too):
 * <ul>
 *   <li>Entity graphs ({@code jakarta.persistence.fetchgraph}, {@code loadgraph}): a graph is made for the entity of
 *       the main query and does not fit a query of the owner entity, and the owner query already names what it reads.
 *       When the main query has a fetch graph, the owner query gets an empty fetch graph of the owner entity instead:
 *       the owner query reads the owners again, and without a graph their other EAGER associations would be loaded
 *       after all (measured: 3 extra selects for 3 owners with an EAGER {@code @ManyToOne}).</li>
 *   <li>The query cache ({@code org.hibernate.cacheable}, {@code org.hibernate.cacheRegion},
 *       {@code jakarta.persistence.cache.retrieveMode}, {@code storeMode}): an owner query answered from the cache may
 *       not fill the fetched collection, and its result is not used anyway.</li>
 *   <li>Locks ({@code org.hibernate.lockMode} and its per-alias keys {@code org.hibernate.lockMode.<alias>},
 *       {@code jakarta.persistence.lock.timeout}, {@code lock.scope}): a pessimistic lock on a {@code left join fetch}
 *       may fail on some databases, which lock rows of an outer join differently (not measured), and a per-alias key
 *       names an alias of the main query that the owner query does not have. The rows were locked by the main query.</li>
 * </ul>
 *
 * <p>Example: for 3 customers and {@code fetch(c -> c.getOrders())}, one query
 * {@code select x from Customer x left join fetch x.orders where x in :owners} with the 3 customers runs after the main
 * query.
 */
final class FetchLoader {

    /** The most owners in one owner query. */
    static final int CHUNK = 500;

    /** The owners per query that is used; tests lower it to check the split. Not changed by the library. */
    static volatile int chunk = CHUNK;

    /** Hint names not given to an owner query: entity graphs, the query cache and locks (see the class comment). */
    private static final Set<String> MAIN_QUERY_ONLY = Set.of(
            "jakarta.persistence.fetchgraph", "jakarta.persistence.loadgraph",
            "javax.persistence.fetchgraph", "javax.persistence.loadgraph",
            "org.hibernate.cacheable", "org.hibernate.cacheRegion",
            "jakarta.persistence.cache.retrieveMode", "jakarta.persistence.cache.storeMode",
            "javax.persistence.cache.retrieveMode", "javax.persistence.cache.storeMode",
            "org.hibernate.lockMode",
            "jakarta.persistence.lock.timeout", "jakarta.persistence.lock.scope",
            "javax.persistence.lock.timeout", "javax.persistence.lock.scope");

    /** The prefix of Hibernate's per-alias lock hints, {@code org.hibernate.lockMode.<alias>}. */
    private static final String ALIAS_LOCK = "org.hibernate.lockMode.";

    /**
     * Checks if a hint of the main query goes to the owner queries.
     *
     * @param name the hint name
     * @return false for entity graph, query cache and lock hints
     */
    static boolean passOn(String name) {
        return !MAIN_QUERY_ONLY.contains(name) && !name.startsWith(ALIAS_LOCK);
    }

    /** The JPA hint name of a fetch graph. */
    private static final String FETCH_GRAPH = "jakarta.persistence.fetchgraph";

    /**
     * Checks if the main query has a fetch graph hint.
     *
     * <p>Example: a query with {@code hint("jakarta.persistence.fetchgraph", graph)} gives true; with a
     * {@code loadgraph} it gives false, because a load graph keeps the EAGER associations as mapped.
     *
     * @param hints the hints of the main query
     * @return true if a {@code jakarta.persistence.fetchgraph} or {@code javax.persistence.fetchgraph} hint is set
     */
    private static boolean hasFetchGraph(QueryHints hints) {
        Map<String, Object> map = hints.asMap();
        return map.get(FETCH_GRAPH) != null || map.get("javax.persistence.fetchgraph") != null;
    }

    private FetchLoader() {
    }

    /**
     * Loads one collection path for the rows of a main query.
     *
     * <p>Example: {@code load(em, orders, Order.class, path(o.getCustomer().getOrders()), model, hints)} reads the
     * orders of each customer of the rows once.
     *
     * @param em       the EntityManager that ran the main query (the rows are in its persistence context)
     * @param rows     the values of the path's root in the main query's rows, for example the entities
     * @param rootType the entity class of the path's root
     * @param path     a collection path ({@link FetchPath#collection()} is true)
     * @param model    the entity model, for the owner class and its HQL entity name
     * @param hints    the hints of the main query, or null
     */
    static void load(EntityManager em, List<?> rows, Class<?> rootType, FetchPath path, EntityModel model, QueryHints hints) {
        loadAll(em, List.of(new Source(rows, rootType, path)), model, hints);
    }

    /**
     * Where the owners of one collection come from: values of one entity in the rows of the main query, and the path
     * from that entity to the collection.
     *
     * <p>Example: for {@code select(o -> new OrderView(o.getId(), o.getCustomer()))} and the fetch
     * {@code o.getCustomer().getOrders()}, the rows are the customers of the second column, the root type is
     * {@code Customer} and the path is {@code [orders]}.
     *
     * @param rows     the values of the entity, one per row (nulls are skipped)
     * @param rootType the entity class of the values
     * @param path     the collection path from the values ({@link FetchPath#root()} is not used)
     */
    record Source(List<?> rows, Class<?> rootType, FetchPath path) {
    }

    /**
     * Loads the collections of several sources (D87 6.4). Sources that reach the same collection of the same owner
     * class are read together: an owner that comes from two sources (for example {@code o} and {@code o.getCustomer()}
     * of one row) is used once, by identity. The groups are read in the order of the sources.
     *
     * <p>Example: for {@code select((o, c) -> new OrderWithCustomer(o, c))}, the sources (the selected customers,
     * {@code [orders]}) and (the selected orders, {@code [customer, orders]}) give one owner query for
     * {@code Customer.orders}.
     *
     * @param em      the EntityManager that ran the main query (the values are in its persistence context)
     * @param sources the sources, each with a collection path
     * @param model   the entity model, for the owner class and its HQL entity name
     * @param hints   the hints of the main query, or null
     */
    static void loadAll(EntityManager em, List<Source> sources, EntityModel model, QueryHints hints) {
        Map<List<Object>, List<Object>> groups = new LinkedHashMap<>();
        Map<List<Object>, Set<Object>> seen = new HashMap<>();
        for (Source source : sources) {
            Class<?> ownerType = ownerType(source.rootType(), source.path(), model);
            String collection = source.path().names().getLast();
            List<Object> key = List.of(ownerType, collection);
            List<Object> owners = groups.computeIfAbsent(key, k -> new ArrayList<>());
            Set<Object> known = seen.computeIfAbsent(key, k -> Collections.newSetFromMap(new IdentityHashMap<>()));
            for (Object owner : owners(source.rows(), source.path())) {
                if (known.add(owner)) owners.add(owner);
            }
        }
        groups.forEach((key, owners) -> {
            if (!owners.isEmpty()) query(em, (Class<?>) key.get(0), (String) key.get(1), owners, model, hints);
        });
    }

    /**
     * The class that owns the collection of a path: the root type followed along the to-one part of the path.
     *
     * @param rootType the entity class of the path's root
     * @param path     the collection path
     * @param model    the entity model
     * @return the owner class, for example {@code Customer} for {@code Order} and {@code [customer, orders]}
     */
    private static Class<?> ownerType(Class<?> rootType, FetchPath path, EntityModel model) {
        List<String> names = path.names();
        Class<?> ownerType = rootType;
        for (int i = 0; i < names.size() - 1; i++) {
            String name = names.get(i);
            Class<?> type = ownerType;
            ownerType = model.property(type, name).map(EntityModel.Property::javaType)
                    .orElseThrow(() -> LqlMessage.INTERNAL_ERROR.exception("fetch path " + path + ": no " + type.getName() + "." + name));
        }
        return ownerType;
    }

    /**
     * Runs the owner queries of one collection, at most {@link #chunk} owners at a time.
     *
     * @param em         the EntityManager of the main query
     * @param ownerType  the owner class
     * @param collection the collection property
     * @param owners     the owners, each once
     * @param model      the entity model, for the HQL entity name
     * @param hints      the hints of the main query, or null
     */
    private static void query(EntityManager em, Class<?> ownerType, String collection, List<Object> owners,
                              EntityModel model, QueryHints hints) {
        String hql = "select x from " + model.entityName(ownerType) + " x left join fetch x." + collection
                + " where x in :owners";
        boolean fetchGraph = hints != null && hasFetchGraph(hints);
        int size = chunk;
        for (int from = 0; from < owners.size(); from += size) {
            Query q = em.createQuery(hql);
            if (hints != null) hints.apply(q, FetchLoader::passOn);
            // the owner query reads the owners again; an empty graph keeps their other EAGER associations unloaded
            if (fetchGraph) q.setHint(FETCH_GRAPH, em.createEntityGraph(ownerType));
            q.setParameter("owners", owners.subList(from, Math.min(owners.size(), from + size)));
            q.getResultList();
        }
    }

    /**
     * Follows the to-one part of the path from each row: the owners of the collection, without nulls, each once.
     *
     * @param rows the root values
     * @param path the collection path
     * @return the owners in the order of the rows
     */
    private static List<Object> owners(List<?> rows, FetchPath path) {
        List<String> names = path.names();
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Object> owners = new ArrayList<>();
        for (Object row : rows) {
            Object v = row;
            for (int i = 0; i < names.size() - 1 && v != null; i++) {
                v = HqlRenderer.readProperty(v, names.get(i), cause -> notReadable(path, cause));
            }
            if (v != null && seen.add(v)) owners.add(v);
        }
        return owners;
    }

    /**
     * The exception for a path step that cannot be read.
     *
     * @param path  the collection path
     * @param cause the exception of the getter, or null when there is no getter and no field
     * @return the getter's own exception when it is unchecked, else {@code LQL-4999} with the cause kept
     * @throws Error the getter's error as it is (an error is never turned into an exception)
     */
    private static RuntimeException notReadable(FetchPath path, Throwable cause) {
        // the getter itself failed: give its exception as it is
        if (cause instanceof RuntimeException e) return e;
        if (cause instanceof Error e) throw e;
        return LqlMessage.INTERNAL_ERROR.exceptionCausedBy(null, cause, "fetch path " + path + " cannot be read from the row");
    }
}
