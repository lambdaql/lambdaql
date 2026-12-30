package org.lambdaql.query;

import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Subgraph;
import org.hibernate.engine.FetchTiming;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.MappingMetamodel;
import org.hibernate.metamodel.mapping.Association;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.EntityValuedModelPart;
import org.hibernate.metamodel.mapping.ForeignKeyDescriptor;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.sql.results.graph.Fetchable;
import org.lambdaql.engine.ir.FetchPath;
import org.lambdaql.i18n.LqlMessage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a query with {@code lazy(path)} reads (ROADMAP D89, stage 2): every association mapped EAGER except the given
 * paths, as the query without {@code lazy} would. It is made from Hibernate's mapping model, so associations mapped in
 * {@code orm.xml} are seen too, and it does not change after it is made.
 * <ul>
 *   <li>A to-one association that is EAGER (or an inverse one-to-one, which Hibernate cannot make lazy) is named in the
 *       fetch graph of the main query, with a subgraph for its own EAGER associations, and so on.</li>
 *   <li>A collection that is EAGER is not named in the graph: it is read by its own query after the rows, like a
 *       collection of {@code fetch} (ROADMAP D87). A collection in the main query would repeat rows, and Hibernate 6.6
 *       pages such a query in memory (measured).</li>
 *   <li>The walk stops at an entity type that is already on the path from the main entity (a cycle, such as a parent of
 *       the same type): that association stays lazy. An inverse one-to-one there is named without a subgraph.</li>
 *   <li>A given path is not named: it stays lazy, and so does everything under it. An inverse one-to-one cannot be
 *       lazy, so it is named, and only its own associations stay lazy.</li>
 *   <li>Associations inside an embeddable, associations that only a subclass has, and EAGER collections of the elements
 *       of a collection are not named, so they stay lazy.</li>
 * </ul>
 *
 * <p>Example: for {@code Root} with EAGER {@code mid} (which has an EAGER {@code leaf} and an EAGER list {@code items})
 * and EAGER {@code other}, {@code lazy(r -> r.getOther())} gives the graph {@code {mid{leaf}}} and the collection
 * {@code root0.mid.items}.
 */
final class LazyPlan {

    /**
     * The to-one associations to name under one entity, each with the node of its own entity.
     *
     * @param attributes the attribute names in mapping order, each with its node
     */
    record Node(Map<String, Node> attributes) {
        static final Node EMPTY = new Node(Map.of());
    }

    /**
     * An EAGER collection read by its own query.
     *
     * @param path      the path from the main entity, with {@link FetchPath#collection()} true
     * @param ownerType the entity class that has the collection
     * @param name      the collection property
     * @param element   the node of the element entity, or null for a collection of values
     */
    record EagerCollection(FetchPath path, Class<?> ownerType, String name, Node element) {
    }

    private final MappingMetamodel mapping;
    private final Class<?> entityClass;
    private final List<FetchPath> lazy;
    private final Node root;
    private final List<EagerCollection> collections;

    private LazyPlan(MappingMetamodel mapping, Class<?> entityClass, List<FetchPath> lazy) {
        this.mapping = mapping;
        this.entityClass = entityClass;
        this.lazy = List.copyOf(lazy);
        List<EagerCollection> found = new ArrayList<>();
        Set<Class<?>> path = new LinkedHashSet<>();
        path.add(entityClass);
        this.root = walk(entityClass, List.of(), path, found);
        this.collections = List.copyOf(found);
    }

    /**
     * Makes the plan of a query.
     *
     * @param factory     the persistence unit (a Hibernate session factory)
     * @param entityClass the main entity class
     * @param lazy        the paths given to {@code lazy}, each from the main entity (root 0)
     * @return the plan
     */
    static LazyPlan of(EntityManagerFactory factory, Class<?> entityClass, List<FetchPath> lazy) {
        return new LazyPlan(factory.unwrap(SessionFactoryImplementor.class).getMappingMetamodel(), entityClass, lazy);
    }

    /** The main entity class. */
    Class<?> entityClass() {
        return entityClass;
    }

    /** The paths given to {@code lazy}. */
    List<FetchPath> lazy() {
        return lazy;
    }

    /**
     * The EAGER collections that are read by their own queries, as fetch paths from the main entity.
     *
     * @return the paths, in mapping order
     */
    List<FetchPath> collections() {
        return collections.stream().map(EagerCollection::path).toList();
    }

    /** The to-one tree of the main entity, for tests. */
    Node root() {
        return root;
    }

    /**
     * Makes the fetch graph of the main query with the query's entity manager.
     *
     * @param em the entity manager that made the query
     * @return a new graph
     */
    EntityGraph<?> graph(EntityManager em) {
        EntityGraph<?> graph = em.createEntityGraph(entityClass);
        root.attributes().forEach((name, node) -> {
            if (node.attributes().isEmpty()) graph.addAttributeNodes(name);
            else fill(graph.addSubgraph(name), node);
        });
        return graph;
    }

    /**
     * Makes the fetch graph of an owner query (ROADMAP D87): the owners are already read, so only the collection is
     * named, with the EAGER to-one associations of its elements. Other associations of the owners keep the state the
     * main query gave them.
     *
     * @param em         the entity manager of the main query
     * @param ownerType  the entity class that has the collection
     * @param collection the collection property
     * @return a new graph
     */
    EntityGraph<?> ownerGraph(EntityManager em, Class<?> ownerType, String collection) {
        Node element = null;
        boolean known = false;
        for (EagerCollection c : collections) {
            if (c.ownerType() == ownerType && c.name().equals(collection)) {
                element = c.element();
                known = true;
                break;
            }
        }
        if (!known) element = elementNode(ownerType, collection);   // a collection of fetch
        EntityGraph<?> graph = em.createEntityGraph(ownerType);
        if (element == null || element.attributes().isEmpty()) graph.addAttributeNodes(collection);
        else fill(graph.addSubgraph(collection), element);
        return graph;
    }

    /**
     * Checks that no fetch path needs an association that {@code lazy} keeps lazy: a fetch path that is a lazy path, or
     * goes through one.
     *
     * @param fetch the fetch paths of the query
     * @param roots the entity class of each entity parameter, for the message
     * @throws org.lambdaql.exception.TranslationException if a fetch path meets a lazy path ({@code LQL-3083})
     */
    void checkFetch(FetchPlan fetch, List<Class<?>> roots) {
        for (FetchPath f : fetch.paths()) {
            if (f.root() != 0) continue;
            for (FetchPath l : lazy) {
                if (f.names().size() >= l.names().size() && f.names().subList(0, l.names().size()).equals(l.names())) {
                    throw LqlMessage.LAZY_AND_FETCH.exception(text(l, roots), text(f, roots));
                }
            }
        }
    }

    private static String text(FetchPath path, List<Class<?>> roots) {
        return roots.get(path.root()).getSimpleName() + "." + String.join(".", path.names());
    }

    /**
     * The names of the inverse one-to-one associations ({@code @OneToOne(mappedBy)}, also in {@code orm.xml}) of an
     * entity: Hibernate cannot make them lazy without bytecode enhancement (ROADMAP D89).
     *
     * @param factory     the persistence unit
     * @param entityClass the entity class
     * @return the property names, in mapping order
     */
    static List<String> inverseOneToOnes(EntityManagerFactory factory, Class<?> entityClass) {
        EntityMappingType type = factory.unwrap(SessionFactoryImplementor.class).getMappingMetamodel().getEntityDescriptor(entityClass);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < type.getNumberOfAttributeMappings(); i++) {
            AttributeMapping a = type.getAttributeMapping(i);
            if (!(a instanceof PluralAttributeMapping) && a instanceof EntityValuedModelPart && inverse(a)) {
                names.add(a.getAttributeName());
            }
        }
        return names;
    }

    // ------------------------------------------------------------------ the walk

    private Node walk(Class<?> type, List<String> prefix, Set<Class<?>> path, List<EagerCollection> found) {
        EntityMappingType mapping = this.mapping.getEntityDescriptor(type);
        Map<String, Node> attributes = new LinkedHashMap<>();
        for (int i = 0; i < mapping.getNumberOfAttributeMappings(); i++) {
            AttributeMapping a = mapping.getAttributeMapping(i);
            String name = a.getAttributeName();
            List<String> names = append(prefix, name);
            if (a instanceof PluralAttributeMapping plural) {
                if (found == null || !eager(plural) || isLazy(names)) continue;
                Class<?> element = elementType(plural);
                Node node = null;
                if (element != null) {
                    Set<Class<?>> inner = new LinkedHashSet<>(path);
                    inner.add(element);
                    node = path.contains(element) ? Node.EMPTY : walk(element, null, inner, null);
                }
                found.add(new EagerCollection(new FetchPath(0, names, true), type, name, node));
            } else if (a instanceof EntityValuedModelPart part) {
                boolean inverse = inverse(a);
                if (!inverse && !eager((Fetchable) a)) continue;
                Class<?> target = part.getEntityMappingType().getMappedJavaType().getJavaTypeClass();
                if ((prefix != null && isLazy(names)) || path.contains(target)) {
                    if (inverse) attributes.put(name, Node.EMPTY);   // cannot be lazy: joined, its own associations lazy
                    continue;
                }
                Set<Class<?>> inner = new LinkedHashSet<>(path);
                inner.add(target);
                attributes.put(name, walk(target, prefix == null ? null : names, inner, prefix == null ? null : found));
            }
        }
        return attributes.isEmpty() ? Node.EMPTY : new Node(Collections.unmodifiableMap(attributes));
    }

    /** The node of the elements of a collection that the plan did not find (a collection of {@code fetch}). */
    private Node elementNode(Class<?> ownerType, String collection) {
        AttributeMapping a = mapping.getEntityDescriptor(ownerType).findAttributeMapping(collection);
        if (!(a instanceof PluralAttributeMapping plural)) return null;
        Class<?> element = elementType(plural);
        if (element == null) return null;
        Set<Class<?>> path = new LinkedHashSet<>(List.of(entityClass, ownerType, element));
        return ownerType == element || entityClass == element ? Node.EMPTY : walk(element, null, path, null);
    }

    private boolean isLazy(List<String> names) {
        for (FetchPath l : lazy) {
            if (l.names().equals(names)) return true;
        }
        return false;
    }

    private static List<String> append(List<String> prefix, String name) {
        if (prefix == null) return List.of(name);
        List<String> names = new ArrayList<>(prefix);
        names.add(name);
        return names;
    }

    private static boolean eager(Fetchable f) {
        return f.getMappedFetchOptions().getTiming() == FetchTiming.IMMEDIATE;
    }

    private static boolean inverse(AttributeMapping a) {
        return a instanceof Association association && association.getSideNature() == ForeignKeyDescriptor.Nature.TARGET;
    }

    private static Class<?> elementType(PluralAttributeMapping plural) {
        return plural.getElementDescriptor() instanceof EntityValuedModelPart e
                ? e.getEntityMappingType().getMappedJavaType().getJavaTypeClass() : null;
    }

    private static void fill(Subgraph<?> graph, Node node) {
        node.attributes().forEach((name, child) -> {
            if (child.attributes().isEmpty()) graph.addAttributeNodes(name);
            else fill(graph.addSubgraph(name), child);
        });
    }
}
