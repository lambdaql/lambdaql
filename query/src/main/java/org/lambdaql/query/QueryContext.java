package org.lambdaql.query;

import org.lambdaql.i18n.LqlMessage;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.lambdaql.engine.decode.ConditionReducer;
import org.lambdaql.engine.decode.Decoder;
import org.lambdaql.engine.ir.Assignment;
import org.lambdaql.engine.ir.Expr;
import org.lambdaql.engine.ir.FetchPath;
import org.lambdaql.engine.ir.Pred;
import org.lambdaql.engine.ir.SortItem;
import org.lambdaql.engine.load.BytecodeLoader;
import org.lambdaql.engine.load.LambdaRef;
import org.lambdaql.engine.load.SerializedLambdaExtractor;
import org.lambdaql.engine.sem.EntityModel;
import org.lambdaql.engine.sem.JpaEntityModel;
import org.lambdaql.engine.sem.Normalizer;
import org.lambdaql.engine.sem.AssignmentReader;
import org.lambdaql.engine.render.HqlRenderer;
import org.lambdaql.engine.sem.SortReader;
import org.objectweb.asm.Type;
import jakarta.persistence.NonUniqueResultException;
import jakarta.persistence.TransactionRequiredException;
import jakarta.persistence.TypedQuery;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Shared state of one {@link QueryBuilder}: how to get an {@link EntityManager}, the entity model,
 * and the cache of analyzed lambdas.
 * <p>
 * A lambda is analyzed only once per lambda class (one class per place in your code).
 * Later calls only read the captured values again.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java">SelectQueryTest</a>):
 * {@snippet class="org.lambdaql.query.SelectQueryTest" region="to-hql"}
 */
public final class QueryContext {

    private final EntityManagerFactory emf;
    private final EntityManager sharedEntityManager;
    private final org.lambdaql.engine.sem.RowModel model;

    /** The context of a read-only transaction handle: DML fails with {@code LQL-4058} before any SQL (D88 5.2). */
    private final boolean readOnly;

    /**
     * The check of a transaction handle, run at the start of every execution (D88 5.2): the thread check, then
     * {@code LQL-4057} once the handle has ended or is closed. So a query object built while the handle was open
     * cannot run after it ended. {@code null} for an ordinary context.
     */
    private final Runnable guard;

    /**
     * Creates a context.
     *
     * @param emf                 the factory; used to create an {@link EntityManager} when {@code sharedEntityManager} is null
     * @param sharedEntityManager an entity manager to use for every query (for example Spring's transaction-bound proxy), or null
     */
    QueryContext(EntityManagerFactory emf, EntityManager sharedEntityManager) {
        this.emf = emf;
        this.sharedEntityManager = sharedEntityManager;
        this.readOnly = false;
        this.guard = null;
        this.shared = shared(emf != null ? emf : sharedEntityManager.getEntityManagerFactory(),
                sharedEntityManager != null ? sharedEntityManager.getMetamodel() : emf.getMetamodel());
        this.model = shared.model;
    }

    /**
     * Creates the context of a transaction handle. It uses the persistence unit and the shared analysis state of the
     * builder that opened the handle, so the handle neither looks the state up again nor analyzes a lambda again. (A
     * local-mode handle's session reports Hibernate's own session factory, not the factory given to the builder, for
     * example Spring's proxy; looked up by that factory, the handle would get another cache and other policies.)
     *
     * @param parent        the context of the builder that opened the handle
     * @param entityManager the entity manager of the handle's transaction; every query runs with it
     * @param readOnly      {@code true} for a read-only transaction handle: UPDATE, INSERT, DELETE and upsert fail
     *                      with {@code LQL-4058} before any SQL is sent
     * @param guard         the check of the handle, run before every execution
     */
    QueryContext(QueryContext parent, EntityManager entityManager, boolean readOnly, Runnable guard) {
        this.emf = parent.factory();
        this.sharedEntityManager = entityManager;
        this.readOnly = readOnly;
        this.guard = guard;
        this.shared = parent.shared;
        this.model = shared.model;
    }

    /**
     * What every {@code QueryBuilder} on one persistence unit shares: the entity model (with the row types of derived
     * tables) and the analysis results. The results depend only on the lambda, the entity types of its parameters and
     * the entity model, so a new {@code QueryBuilder} does not analyze a lambda again. The cache is a
     * {@link ClassValue}: an entry goes away with its lambda class, so redeploying or reloading classes does not keep
     * old class loaders alive.
     */
    private static final class Shared {
        final org.lambdaql.engine.sem.RowModel model;
        final ClassValue<Map<AnalysisKey, Object>> analyses = new ClassValue<>() {
            @Override
            protected Map<AnalysisKey, Object> computeValue(Class<?> type) {
                return new ConcurrentHashMap<>();
            }
        };

        /**
         * Result builders by result shape and class loader. Looking up the constructor again for every query was a
         * visible part of a select query's time (benchmark, 2026-11-23). The key compares the shape by value, so the
         * same shape from many queries uses one entry.
         */
        final Map<ProjectorKey, Projector> projectors = new ConcurrentHashMap<>();

        /** The plans of {@code lazy(path)} by main entity class and paths (ROADMAP D89 stage 2). */
        final Map<List<Object>, LazyPlan> lazyPlans = new ConcurrentHashMap<>();

        /** The HQL shape cache of this persistence unit. */
        final ShapeStore shapes = new ShapeStore();

        /**
         * The kept keys of outside sorts by main entity class, checked path and direction (ROADMAP D98, stage 2), at most
         * {@link #MAX_PATH_SORTS}. The same sort gives the same key objects on every call, so the query can use the
         * HQL shape cache.
         */
        final Map<PathSortKey, List<SortItem>> pathSorts = new ConcurrentHashMap<>();

        Shared(jakarta.persistence.metamodel.Metamodel metamodel) {
            this.model = new org.lambdaql.engine.sem.RowModel(new JpaEntityModel(metamodel));
        }
    }

    /**
     * The most outside sort keys kept per persistence unit. The names can come from a request parameter; an outside sort
     * after this many is made for its call alone and is not cached (it still runs).
     */
    static final int MAX_PATH_SORTS = 1_000;

    /**
     * The key of kept outside sort keys.
     *
     * @param root      the main entity class
     * @param path      the property path after the sort policy check
     * @param direction the direction and NULL position
     */
    private record PathSortKey(Class<?> root, String path, Direction direction) {
    }

    /**
     * The key of a shared result builder.
     *
     * @param projection the result shape
     * @param loader     the class loader that sees the result class
     */
    private record ProjectorKey(org.lambdaql.engine.sem.SelectReader.Projection projection, ClassLoader loader) {
    }

    /**
     * The result builder of a shape, made once per persistence unit and shared by all queries (D47).
     *
     * @param projection the result shape (columns and the constructor to call)
     * @param loader     the class loader that sees the result class
     * @return the builder
     */
    Projector projector(org.lambdaql.engine.sem.SelectReader.Projection projection, ClassLoader loader) {
        return shared.projectors.computeIfAbsent(new ProjectorKey(projection, loader), k -> new Projector(projection, loader));
    }

    private static final FactoryMap<Shared> SHARED = new FactoryMap<>();

    /** Test hook: how many lambdas were analyzed (not found in the shared cache). Not public API. */
    static final java.util.concurrent.atomic.AtomicLong ANALYSES = new java.util.concurrent.atomic.AtomicLong();

    /**
     * Whether the HQL shape cache is on: the system property {@code lambdaql.hqlCache}, read once when this class is
     * loaded. On unless the value is {@code false}.
     *
     * <p>Example: {@code -Dlambdaql.hqlCache=false} renders every query as before.
     */
    static final boolean HQL_CACHE = cacheEnabled(System.getProperty("lambdaql.hqlCache"));

    /**
     * Test hook: how many calls used a kept HQL template (the shape cache). A {@code LongAdder}, so threads that count
     * at the same time do not wait on one memory location. Not public API.
     */
    static final java.util.concurrent.atomic.LongAdder SHAPE_HITS = new java.util.concurrent.atomic.LongAdder();

    /** Test hook: how many calls of a cacheable shape found no fitting template and were rendered. Not public API. */
    static final java.util.concurrent.atomic.LongAdder SHAPE_MISSES = new java.util.concurrent.atomic.LongAdder();

    /**
     * Reads the value of the system property {@code lambdaql.hqlCache}.
     *
     * <p>Example: {@code cacheEnabled(null)} and {@code cacheEnabled("true")} give {@code true};
     * {@code cacheEnabled("false")} gives {@code false}.
     *
     * @param value the property value, or null when it is not set
     * @return {@code false} only for {@code "false"}
     */
    static boolean cacheEnabled(String value) {
        return !"false".equals(value);
    }

    /**
     * The HQL shape cache of this persistence unit, for {@link org.lambdaql.engine.render.HqlRenderer#withShapeCache}.
     *
     * <p>Example: {@code new HqlRenderer(model, loader).withShapeCache(context.shapeCache())}.
     *
     * @return the cache, or {@code null} when {@code lambdaql.hqlCache=false}
     */
    org.lambdaql.engine.render.ShapeCache shapeCache() {
        return HQL_CACHE ? shared.shapes : null;
    }

    /**
     * The HQL shape cache of one persistence unit: for each anchor lambda class, a map from shape key to the immutable
     * list of its templates, kept in a {@link ClassValue} so the entries go away with that class. Adding never locks:
     * it publishes a new list with {@code putIfAbsent} or {@code replace(key, old, new)} and tries again when another
     * thread changed the list first.
     *
     * <p>The number of shapes of an anchor class is counted next to its map. A new shape first takes a place in the
     * count ({@code compareAndSet}), then publishes its list; when another thread published the same shape first, the
     * place is given back. So the count never goes over {@link #MAX_SHAPES} and, once no add is running, it is the
     * number of published shapes.
     *
     * <p>Example: the first call of {@code byPrice(100.0)} adds one template under the class of its lambda; the second
     * call finds it with one map lookup.
     */
    private static final class ShapeStore implements org.lambdaql.engine.render.ShapeCache {

        /**
         * The shapes kept under one anchor class.
         *
         * <p>Example: after calls of one shape, {@code byKey} has one entry and {@code count} is 1.
         */
        private static final class Shapes {
            final Map<org.lambdaql.engine.render.ShapeKey, List<org.lambdaql.engine.render.RenderTemplate>> byKey =
                    new ConcurrentHashMap<>();
            final java.util.concurrent.atomic.AtomicInteger count = new java.util.concurrent.atomic.AtomicInteger();
        }

        private final ClassValue<Shapes> shapes = new ClassValue<>() {
            @Override
            protected Shapes computeValue(Class<?> type) {
                return new Shapes();
            }
        };

        @Override
        public List<org.lambdaql.engine.render.RenderTemplate> templates(Class<?> anchor, org.lambdaql.engine.render.ShapeKey key) {
            List<org.lambdaql.engine.render.RenderTemplate> v = shapes.get(anchor).byKey.get(key);
            return v == null ? List.of() : v;
        }

        @Override
        public void add(Class<?> anchor, org.lambdaql.engine.render.ShapeKey key, org.lambdaql.engine.render.RenderTemplate template) {
            Shapes known = shapes.get(anchor);
            while (true) {
                List<org.lambdaql.engine.render.RenderTemplate> old = known.byKey.get(key);
                if (old == null) {
                    int n = known.count.get();
                    if (n >= MAX_SHAPES) return;                      // this anchor class keeps no more shapes
                    if (!known.count.compareAndSet(n, n + 1)) continue;   // another thread added a shape first; look again
                    if (known.byKey.putIfAbsent(key, List.of(template)) == null) return;
                    known.count.decrementAndGet();                    // another thread published this shape first
                    continue;
                }
                if (old.size() >= MAX_TEMPLATES) return;
                for (org.lambdaql.engine.render.RenderTemplate t : old) {
                    if (t.sameAs(template)) return;
                }
                List<org.lambdaql.engine.render.RenderTemplate> longer = new java.util.ArrayList<>(old.size() + 1);
                longer.addAll(old);
                longer.add(template);
                if (known.byKey.replace(key, old, List.copyOf(longer))) return;
            }
        }

        @Override
        public boolean hasRoom(Class<?> anchor) {
            return shapes.get(anchor).count.get() < MAX_SHAPES;
        }

        /**
         * Test hook: the number of templates of each shape kept under an anchor class, in no fixed order. Not public API.
         *
         * <p>Example: after the calls of one shape with two sets of decisions, {@code kept(anchor)} is {@code [2]}.
         *
         * @param anchor the class of the first lambda of the queries
         * @return one number per kept shape
         */
        List<Integer> kept(Class<?> anchor) {
            List<Integer> sizes = new java.util.ArrayList<>();
            for (List<org.lambdaql.engine.render.RenderTemplate> list : shapes.get(anchor).byKey.values()) {
                sizes.add(list.size());
            }
            return sizes;
        }

        @Override
        public void hit() {
            SHAPE_HITS.increment();
        }

        @Override
        public void miss() {
            SHAPE_MISSES.increment();
        }
    }

    /**
     * Test hook: the number of templates of each HQL shape kept under an anchor lambda class, in no fixed order. Not
     * public API.
     *
     * <p>Example: after calls of one shape with two sets of decisions, {@code keptShapes(where.getClass())} is
     * {@code [2]}.
     *
     * @param anchor the class of the first lambda of the queries
     * @return one number per kept shape; empty when nothing is kept
     */
    List<Integer> keptShapes(Class<?> anchor) {
        return shared.shapes.kept(anchor);
    }

    private final Shared shared;

    private static Shared shared(EntityManagerFactory factory, jakarta.persistence.metamodel.Metamodel metamodel) {
        // a closed factory is never used again; its entry would stay because the model refers to the factory
        return SHARED.computeIfAbsent(factory, f -> new Shared(metamodel), QueryContext::isOpen);
    }

    private static boolean isOpen(EntityManagerFactory f) {
        try {
            return f.isOpen();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * The key of one analysis within a lambda class. A generic helper such as
     * {@code <T extends Named> where(e -> e.getName() == null)} is one lambda class for every entity it is called
     * with, and the analysis reads the entity model of each parameter (nullability, property kind), so the entity
     * types are part of the key.
     *
     * @param kind  the kind of analysis ({@code where}, {@code select}, ...)
     * @param roots the entity class of each entity parameter
     * @param extra other inputs of the analysis, or null
     */
    private record AnalysisKey(String kind, List<Class<?>> roots, Object extra) {
    }

    /** One analysis of a lambda without entity parameters, shared by all builders on this persistence unit. */
    private <V> V cached(LambdaRef ref, String kind, java.util.function.Supplier<V> analysis) {
        return cached(ref, new AnalysisKey(kind, List.of(), null), analysis);
    }

    /** One analysis of a lambda for the given entity types, shared by all builders on this persistence unit. */
    private <V> V cached(LambdaRef ref, String kind, List<Class<?>> roots, java.util.function.Supplier<V> analysis) {
        return cached(ref, new AnalysisKey(kind, List.copyOf(roots), null), analysis);
    }

    /**
     * One analysis for a key. There is no lock while the analysis runs: it can need a connection (the SARGable check), and
     * a thread that already holds the last connection must not wait for a thread that waits for one. Two threads may
     * analyze the same new lambda at the same time; the first result is used by both.
     */
    @SuppressWarnings("unchecked")
    private <V> V cached(LambdaRef ref, AnalysisKey key, java.util.function.Supplier<V> analysis) {
        Map<AnalysisKey, Object> known = shared.analyses.get(ref.lambdaClass());
        Object v = known.get(key);
        if (v != null) return (V) v;
        ANALYSES.incrementAndGet();
        V made = analysis.get();
        Object first = known.putIfAbsent(key, made);
        return first != null ? (V) first : made;
    }

    /**
     * Checks the database functions in an analysis result once, when it goes into the cache:
     * a function with its own SQL name must be registered, and a name must not be a Hibernate built-in (FN8).
     */
    private <X> X checked(X analyzed) {
        for (Expr.Func f : org.lambdaql.engine.sem.SqlFunctions.calls(analyzed)) {
            if (f.builtin() || org.lambdaql.engine.sem.SqlFunctions.isRegistered(f.key())) continue;
            if (!f.sql().equals(f.key())) throw LqlMessage.FUNCTION_NOT_REGISTERED.exception(f.key());
            if (HibernateFunctions.isKnown(factory(), f.key())) throw LqlMessage.FUNCTION_BUILTIN_NAME.exception(f.key());
        }
        return analyzed;
    }

    /** The outside sort policy of this persistence unit (ROADMAP D43). */
    SortPolicy sortPolicy() {
        return SortPolicy.effective(factory());
    }

    /**
     * Returns the persistence unit of this context: the factory given to the builder, or the factory of its entity
     * manager.
     *
     * @return the entity manager factory
     */
    EntityManagerFactory factory() {
        return emf != null ? emf : sharedEntityManager.getEntityManagerFactory();
    }

    /**
     * The plan of {@code lazy(path)} for a main entity and its lazy paths (ROADMAP D89 stage 2), made once per
     * persistence unit and shared by all queries.
     *
     * @param entityClass the main entity class
     * @param paths       the lazy paths, each from the main entity
     * @return the plan
     */
    LazyPlan lazyPlan(Class<?> entityClass, List<FetchPath> paths) {
        return shared.lazyPlans.computeIfAbsent(List.of(entityClass, List.copyOf(paths)),
                k -> LazyPlan.of(factory(), entityClass, paths));
    }

    /** Runs the check of a transaction handle, if this context belongs to one (see {@link #guard}). */
    private void guard() {
        if (guard != null) guard.run();
    }


    /**
     * Runs a procedure call (ROADMAP M11, D30): analysis is cached per lambda class, the argument values are computed
     * on every run. With an {@code EntityManagerFactory} the call gets its own transaction; with a shared entity
     * manager it runs in the caller's transaction, or with auto-commit when there is none (PR9).
     *
     * @param procs   the stub interface
     * @param lambda  the call lambda
     * @param returns {@code true} for {@code call}, {@code false} for {@code exec}
     * @return the result
     */
    Object procedure(Class<?> procs, Object lambda, boolean returns) {
        guard();
        LambdaRef ref = read(lambda);
        var call = cached(ref, "proc", () -> org.lambdaql.engine.sem.ProcedureReader.readCall(ref, procs, returns));
        Object[] values = hostValues(call.args(), ref);
        return procedureWork(em -> ProcedureRunner.call(em, model, call, values, !returns));
    }

    /**
     * Runs a database function on its own (ROADMAP M11, PR6).
     *
     * @param lambda the call lambda {@code () -> Fns.f(x)}
     * @return the function value
     */
    Object function(Object lambda) {
        guard();
        LambdaRef ref = read(lambda);
        var call = cached(ref, "fn", () -> checked(org.lambdaql.engine.sem.ProcedureReader.readFunction(ref)));
        Object[] values = hostValues(call.args(), ref);
        return procedureWork(em -> ProcedureRunner.function(em, call, values));
    }

    private static Object[] hostValues(List<Expr> args, LambdaRef ref) {
        var evaluator = new org.lambdaql.engine.sem.HostEvaluator(ref.classLoader());
        Object[] captured = ref.capturedArgs();
        return args.stream().map(a -> evaluator.eval(a, captured)).toArray();
    }

    /** Registers the row type of a derived table or CTE, so lambdas can read its columns (ROADMAP M8-2). */
    void registerRow(Class<?> row) {
        model.register(row);
    }

    private <R> R procedureWork(Function<EntityManager, R> work) {
        if (sharedEntityManager != null) return work.apply(sharedEntityManager);
        return inTransaction(work);
    }

    /**
     * Returns the entity model.
     *
     * @return the model that reads the JPA metamodel
     */
    public EntityModel model() {
        return model;
    }

    /**
     * Binds one parameter. A {@code BigDecimal} (or a list of them) is bound with its own type: the renderer uses it
     * for a value such as 2.5 compared with a whole-number column, which Hibernate would otherwise refuse or cut to
     * the column type (D48 B8). The {@code Class} form is used because Hibernate 6.6 and 7 both have it; the form with a
     * Hibernate type has another signature in each version.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void bindParameter(jakarta.persistence.Query q, String name, Object value) {
        if (value instanceof java.math.BigDecimal d) {
            q.unwrap(org.hibernate.query.Query.class).setParameter(name, d, java.math.BigDecimal.class);
        } else if (value instanceof java.util.Collection<?> c && !c.isEmpty()
                && c.stream().allMatch(java.math.BigDecimal.class::isInstance)) {
            @SuppressWarnings("unchecked") java.util.Collection<java.math.BigDecimal> list = (java.util.Collection<java.math.BigDecimal>) c;
            q.unwrap(org.hibernate.query.Query.class).setParameterList(name, list, java.math.BigDecimal.class);
        } else {
            q.setParameter(name, value);
        }
    }

    /**
     * Analyzes a condition lambda (cached per lambda class).
     *
     * @param ref   the lambda
     * @param roots entity class of each lambda parameter
     * @return the normalized condition (without captured values; they are read at run time)
     */
    Pred analyzeWhere(LambdaRef ref, List<Class<?>> roots) {
        if (!ref.isLambdaBody()) {
            throw LqlMessage.METHOD_REFERENCE_IN_WHERE.exceptionAt(ref.describe());
        }
        return cached(ref, "where", roots, () -> {
            var graph = Decoder.decodePredicate(ref, BytecodeLoader.load(ref));
            Pred pred = ConditionReducer.reduce(graph, ref.describe());
            Pred normalized = checked(Normalizer.normalize(pred, roots, model, ref.classLoader(), ref.describe()));
            // PR8: functions that keep the condition from using an index (once per lambda)
            withEntityManager(em -> {
                SargableCheck.check(em, normalized, roots, ref.describe(), SargablePolicy.effective(factory()));
                return null;
            });
            return normalized;
        });
    }

    /**
     * Analyzes a sort lambda with the builder (cached per lambda class).
     * Run-time directions stay as expressions and are read on every run (S10).
     *
     * @param ref   the lambda {@code (o, by) -> by...}
     * @param roots entity class of each entity parameter
     * @return the sort keys
     */
    List<SortItem> analyzeSortBy(LambdaRef ref, List<Class<?>> roots) {
        return cached(ref, "sort", roots, () -> {
            List<SortItem> items = checked(SortReader.readSortBy(ref, roots, model));
            LobCheck.check(model, roots, items.stream().map(SortItem::key).toList(), "order by");
            return items;
        });
    }

    /**
     * Gives the keys of an outside sort by a property path: the same objects on every call with the same sort, so
     * the query can use the HQL shape cache (ROADMAP D98, stage 2). After {@link #MAX_PATH_SORTS} kept sorts,
     * a new sort is made for this call alone and the query is not cached.
     *
     * <p>Example: {@code pathSort(Order.class, "customer.name", Direction.DESC, false)}.
     *
     * @param root      the main entity class
     * @param path      the property path, already checked by the sort policy
     * @param direction the direction and NULL position
     * @param reversed  {@code true} to reverse the key ({@code SortSpec.reversed()})
     * @return the sort keys for the renderer
     * @throws IllegalArgumentException if a part of the path is not a property (see {@link SortReader#readPath})
     */
    HqlRenderer.SortBound pathSort(Class<?> root, String path, Direction direction, boolean reversed) {
        PathSortKey key = new PathSortKey(root, path, direction);
        List<SortItem> kept = shared.pathSorts.get(key);
        if (kept != null) return HqlRenderer.SortBound.kept(kept, reversed);
        Expr column = SortReader.readPath(path, root, model);
        List<SortItem> items = List.of(new SortItem(column, SortItem.Kind.SORT, new Expr.Const(direction, Type.getType(Direction.class))));
        if (shared.pathSorts.size() >= MAX_PATH_SORTS) return new HqlRenderer.SortBound(items, new Object[0], reversed);
        List<SortItem> first = shared.pathSorts.putIfAbsent(key, items);
        return HqlRenderer.SortBound.kept(first != null ? first : items, reversed);
    }

    /**
     * Analyzes a one-key sort lambda with a direction given at run time ({@code orderBy(key, direction)}), cached per
     * lambda class and direction, so the same lambda and direction give the same keys on every call
     * (ROADMAP D98, stage 2).
     *
     * @param ref       the lambda {@code o -> o.getPrice()} or {@code Order::getPrice}
     * @param root      the entity class
     * @param direction the direction and NULL position
     * @return the one sort key
     */
    List<SortItem> analyzeSortKey(LambdaRef ref, Class<?> root, Direction direction) {
        return cached(ref, new AnalysisKey("sortKeyDirection", List.of(root), direction), () -> {
            Expr key = analyzeSortKey(ref, root);
            return List.of(new SortItem(key, SortItem.Kind.SORT, new Expr.Const(direction, Type.getType(Direction.class))));
        });
    }

    /**
     * Analyzes a one-key sort lambda or getter reference (cached per lambda class).
     *
     * @param ref  the lambda {@code o -> o.getPrice()} or {@code Order::getPrice}
     * @param root the entity class
     * @return the normalized key
     */
    Expr analyzeSortKey(LambdaRef ref, Class<?> root) {
        return cached(ref, "sortKey", List.of(root), () -> {
            Expr key = checked(SortReader.readSortKey(ref, root, model));
            LobCheck.check(model, List.of(root), List.of(key), "order by");
            return key;
        });
    }

    /**
     * Analyzes a select lambda (cached per lambda class).
     *
     * @param ref   the lambda
     * @param roots entity class of each entity parameter
     * @return the projection
     */
    org.lambdaql.engine.sem.SelectReader.Projection analyzeSelect(LambdaRef ref, List<Class<?>> roots) {
        return cached(ref, "select", roots, () -> checked(org.lambdaql.engine.sem.SelectReader.readSelect(ref, roots, model)));
    }

    /**
     * A select lambda's result shape and its result builder.
     *
     * @param projection the result shape
     * @param projector  the result builder of that shape
     * @param lambda     the class of the select lambda, or {@code null} when the query that uses this result must not be
     *                   cached by its shape
     */
    record Selected(org.lambdaql.engine.sem.SelectReader.Projection projection, Projector projector, Class<?> lambda) {
    }

    /**
     * Analyzes a select lambda and finds its result builder (both cached per lambda class). Finding the builder by
     * shape hashed the whole shape on every query, about 2% of a grouped query's time (profile, 2027-01-01); here it
     * is found with the lambda.
     *
     * <p>Example: {@code selected(ref, List.of(Order.class)).projector()} builds the rows of {@code o -> new Row(...)}.
     *
     * @param ref   the lambda
     * @param roots entity class of each entity parameter
     * @return the shape and its builder
     */
    Selected selected(LambdaRef ref, List<Class<?>> roots) {
        ClassLoader loader = ref.classLoader();
        return cached(ref, new AnalysisKey("selected", List.copyOf(roots), loader), () -> {
            var projection = analyzeSelect(ref, roots);
            return new Selected(projection, projector(projection, loader), ref.lambdaClass());
        });
    }

    /**
     * Whether a lambda returns its first parameter, as in {@code o -> o} (cached per lambda class). Reading the
     * bytecode again on every {@code count(column)} call cost about 6.7 µs (benchmark, 2027-01-01).
     *
     * @param ref the lambda
     * @return {@code true} if the body is the first parameter
     */
    boolean isWholeRow(LambdaRef ref) {
        return cached(ref, "wholeRow", () -> org.lambdaql.engine.sem.SelectReader.isWholeRow(ref));
    }

    /**
     * Analyzes a fetch lambda (cached per lambda class, ROADMAP D87).
     *
     * @param ref   the lambda {@code o -> o.getCustomer()} or a getter reference
     * @param roots entity class of each entity parameter
     * @return the association path
     * @throws org.lambdaql.exception.LambdaQLException {@code LQL-3072}, {@code LQL-3073} or {@code LQL-3074} if the lambda is
     *                                        not a path of associations
     */
    FetchPath analyzeFetch(LambdaRef ref, List<Class<?>> roots) {
        return cached(ref, "fetch", roots, () -> org.lambdaql.engine.sem.SelectReader.readFetchPath(ref, roots, model));
    }

    /**
     * Analyzes a groupBy lambda (cached per lambda class).
     *
     * @param ref   the lambda
     * @param roots entity class of each entity parameter
     * @return the group keys
     */
    List<Expr> analyzeGroupKeys(LambdaRef ref, List<Class<?>> roots) {
        return cached(ref, "group", roots, () -> {
            List<Expr> keys = checked(org.lambdaql.engine.sem.SelectReader.readGroupKeys(ref, roots, model));
            LobCheck.check(model, roots, keys, "group by");
            return keys;
        });
    }

    /**
     * Analyzes a having lambda: a condition where {@code Agg} calls are allowed (cached per lambda class).
     *
     * @param ref   the lambda
     * @param roots entity class of each entity parameter
     * @return the condition
     */
    Pred analyzeHaving(LambdaRef ref, List<Class<?>> roots) {
        return cached(ref, "having", roots, () -> {
            var graph = Decoder.decodePredicate(ref, BytecodeLoader.load(ref));
            Pred pred = ConditionReducer.reduce(graph, ref.describe());
            return checked(Normalizer.normalize(pred, roots, model, ref.classLoader(), ref.describe(), true));
        });
    }

    /**
     * Runs a rendered query without a result class: one column gives values, many columns give {@code Object[]}.
     *
     * @param query  the HQL and parameters
     * @param offset rows to skip
     * @param limit  most rows, or null
     * @return the rows
     */
    List<?> rows(RenderedQuery query, int offset, Integer limit) {
        return rows(query, offset, limit, null);
    }

    /**
     * Runs a rendered query without a result class, with query hints (ROADMAP D86).
     *
     * @param query  the HQL and parameters
     * @param offset rows to skip
     * @param limit  most rows, or null
     * @param hints  the hints, or null
     * @return the rows
     */
    List<?> rows(RenderedQuery query, int offset, Integer limit, QueryHints hints) {
        guard();
        if (limit != null && limit == 0) return List.of();
        return withEntityManager(em -> values(em, query, offset, limit, hints));
    }

    @SuppressWarnings("unchecked")
    private static List<Object> values(EntityManager em, RenderedQuery query, int offset, Integer limit, QueryHints hints) {
        var q = em.createQuery(query.hql());
        if (hints != null) hints.apply(em, q);
        query.parameters().forEach((k, v) -> bindParameter(q, k, v));
        if (offset > 0) q.setFirstResult(offset);
        if (limit != null) q.setMaxResults(limit);
        return q.getResultList();
    }

    /**
     * Analyzes a setter-form assignment lambda (cached per lambda class).
     *
     * @param ref       the lambda
     * @param roots     entity class of each entity parameter (parameter 0 is the target)
     * @param hostParam a parameter read in Java (the list element), or -1
     * @return the assignments
     */
    List<Assignment> analyzeSetters(LambdaRef ref, List<Class<?>> roots, int hostParam) {
        return analyzeSetters(ref, roots, hostParam, false);
    }

    /**
     * Analyzes a setter-form assignment lambda; {@code Agg} calls are allowed when {@code aggregates} is true
     * (cached per lambda class).
     *
     * @param ref        the lambda
     * @param roots      entity class of each entity parameter (parameter 0 is the target)
     * @param hostParam  a parameter read in Java (the list element), or -1
     * @param aggregates {@code true} for INSERT ... SELECT with aggregates
     * @return the assignments
     */
    List<Assignment> analyzeSetters(LambdaRef ref, List<Class<?>> roots, int hostParam, boolean aggregates) {
        return cached(ref, new AnalysisKey("assign", List.copyOf(roots), List.of(hostParam, aggregates)), () -> checked(AssignmentReader.readSetters(ref, roots, hostParam, model, aggregates)));
    }

    /**
     * Analyzes the assignment lambda of INSERT ... SELECT and moves the source entity to root 0, where the select reads
     * it (cached per lambda class, so the moved trees are the same objects on every call).
     *
     * <p>Example: {@code (t, s) -> t.setName(s.getName())} gives {@code name = e0.name}, with {@code e0} the source.
     *
     * @param ref   the assignment lambda
     * @param roots the target entity class, then the source entity class
     * @return the assignments, with source values at root 0
     * @throws org.lambdaql.exception.TranslationException {@code LQL-3045} when a value reads the target entity
     */
    List<Assignment> analyzeInsertSelect(LambdaRef ref, List<Class<?>> roots) {
        return cached(ref, new AnalysisKey("assignRerooted", List.copyOf(roots), null), () -> {
            List<Assignment> items = analyzeSetters(ref, roots, -1, true).stream()
                    .map(a -> new Assignment(a.target(), AssignmentReader.reroot(a.value(), 1, 0)))
                    .toList();
            for (Assignment a : items) {
                if (AssignmentReader.columns(a.value()).stream().anyMatch(c -> c.root() != 0)) {
                    throw LqlMessage.INSERT_READS_TARGET.exceptionAt(ref.describe(), "insert … select");
                }
            }
            return items;
        });
    }

    /**
     * Runs UPDATE/INSERT/DELETE statements and adds up the changed rows.
     * With an entity manager factory, one new transaction is used for all statements.
     * With a shared entity manager (Spring), the caller's transaction is required; without one this throws
     * {@code TransactionRequiredException} before any SQL is sent.
     *
     * @param statements the statements, run in order
     * @return the sum of the row counts that the database returned
     */
    int executeUpdate(List<RenderedQuery> statements) {
        guard();
        return inTransaction(em -> run(em, statements));
    }

    /**
     * Runs the "one row" protection: reads the ids of the matching rows (at most 2), and changes the row only if
     * there is exactly one, by its id and the same conditions. So the statement can never change more than one row,
     * even if another session adds a matching row in between.
     *
     * @param ids  {@code select e0.id from ... where ...}
     * @param byId the UPDATE/DELETE for one id
     * @return 0 if no row matches, else the count of the statement (1, or 0 if the row stopped matching)
     * @throws NonUniqueResultException if two or more rows match; then nothing is changed
     */
    int executeOne(RenderedQuery ids, java.util.function.Function<Object, RenderedQuery> byId) {
        guard();
        return inTransaction(em -> {
            var q = em.createQuery(ids.hql());
            ids.parameters().forEach((k, v) -> bindParameter(q, k, v));
            q.setMaxResults(2);
            List<?> found = q.getResultList();
            if (found.size() > 1) {
                throw new NonUniqueResultException(LqlMessage.MORE_THAN_ONE_ROW_CHANGED.format(ids.hql()));
            }
            if (found.isEmpty()) return 0;
            return run(em, List.of(byId.apply(found.get(0))));
        });
    }

    /**
     * Checks if an entity manager has a transaction: joined to the current one (JTA, Spring's shared entity manager),
     * or a resource-local transaction that is active (Hibernate answers {@code isJoinedToTransaction()} with false
     * for those, measured). {@code getTransaction()} is not allowed on JTA and Spring shared entity managers.
     */
    private static boolean inTransaction(EntityManager em) {
        if (em.isJoinedToTransaction()) return true;
        try {
            return em.getTransaction().isActive();
        } catch (IllegalStateException notResourceLocal) {
            return false;
        }
    }

    /**
     * Runs DML work in a transaction. With an entity manager factory, a new transaction is used.
     * With a shared entity manager (Spring), the caller's transaction is required: without one this fails
     * before any SQL is sent (author decision 2026-11-16: DML never runs without a transaction).
     * In a read-only transaction handle, this fails with {@code LQL-4058} before any SQL is sent, in every mode
     * (D88 5.2). Procedure calls do not come here with a handle, so they are not checked: their effect is not known.
     *
     * @throws IllegalStateException {@code LQL-4058} in a read-only transaction handle
     */
    private <R> R inTransaction(Function<EntityManager, R> work) {
        guard();
        if (readOnly) throw new IllegalStateException(LqlMessage.TX_READ_ONLY_DML.format());
        if (sharedEntityManager != null) {
            if (!inTransaction(sharedEntityManager)) {
                throw new TransactionRequiredException(LqlMessage.TRANSACTION_REQUIRED.format());
            }
            return work.apply(sharedEntityManager);
        }
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            R r = work.apply(em);
            em.getTransaction().commit();
            return r;
        } finally {
            // still active: the work or the commit threw, also an Error; without a rollback the connection would stay open
            try {
                if (em.getTransaction().isActive()) em.getTransaction().rollback();
            } finally {
                em.close();
            }
        }
    }

    private static int run(EntityManager em, List<RenderedQuery> statements) {
        int n = 0;
        for (RenderedQuery q : statements) {
            var query = em.createQuery(q.hql());
            q.parameters().forEach((k, v) -> bindParameter(query, k, v));
            n += query.executeUpdate();
        }
        return n;
    }

    /**
     * Runs a rendered select query.
     *
     * @param type   the entity class
     * @param query  the HQL and parameters
     * @param offset rows to skip (0 = none)
     * @param limit  most rows to return, or {@code null} for no limit
     * @param <T>    the entity type
     * @return the rows
     */
    <T> List<T> resultList(Class<T> type, RenderedQuery query, int offset, Integer limit) {
        return resultList(type, query, offset, limit, null);
    }

    /**
     * Runs a rendered select query with query hints (ROADMAP D86).
     *
     * @param type   the entity class
     * @param query  the HQL and parameters
     * @param offset rows to skip (0 = none)
     * @param limit  most rows to return, or {@code null} for no limit
     * @param hints  the hints, or null
     * @param <T>    the entity type
     * @return the rows
     */
    <T> List<T> resultList(Class<T> type, RenderedQuery query, int offset, Integer limit, QueryHints hints) {
        guard();
        if (limit != null && limit == 0) return List.of();
        return withEntityManager(em -> select(em, type, query, offset, limit, hints));
    }

    private static <T> List<T> select(EntityManager em, Class<T> type, RenderedQuery query, int offset, Integer limit, QueryHints hints) {
        TypedQuery<T> q = em.createQuery(query.hql(), type);
        if (hints != null) hints.apply(em, q);
        query.parameters().forEach((k, v) -> bindParameter(q, k, v));
        if (offset > 0) q.setFirstResult(offset);
        if (limit != null) q.setMaxResults(limit);
        return q.getResultList();
    }

    /**
     * Runs a rendered entity select and then reads its fetched collections with their own queries (ROADMAP D87 6.2).
     * Without a collection path this is {@link #resultList(Class, RenderedQuery, int, Integer, QueryHints)}: the
     * to-one paths are already in the HQL, so one query is enough.
     * <p>
     * The owner queries fill the collections of the entities in the persistence context, so they must run in the
     * EntityManager of the main query. The EntityManager is chosen this way (D87 6.3):
     * <ul>
     *   <li>{@code new QueryBuilder(emf)}: a new EntityManager for both queries, closed after. The entities are
     *       detached, with their collections loaded.</li>
     *   <li>An EntityManager given to {@code new QueryBuilder(em)}, or a Spring shared EntityManager with a transaction
     *       or an open-in-view EntityManager bound to the thread: that EntityManager, so the entities stay in the
     *       caller's persistence context (changes in a transaction are saved).</li>
     *   <li>A Spring shared EntityManager with nothing bound: it would open a new EntityManager for each call, so a new
     *       EntityManager from its factory is used for both queries and closed after.</li>
     *   <li>Safety net, with JPA calls only: when the given EntityManager does not contain the first row after the main
     *       query (for example a container's transaction-scoped EntityManager outside a transaction), both queries run
     *       again on a new EntityManager from its factory. The main query then runs twice.</li>
     * </ul>
     * Nothing is read and no EntityManager is chosen when {@code limit} is 0; no owner query runs when the main query
     * has no row.
     *
     * @param type   the entity class
     * @param query  the HQL and parameters of the main query
     * @param offset rows to skip (0 = none)
     * @param limit  most rows to return, or {@code null} for no limit
     * @param hints  the hints, or null; they go to the owner queries too (see {@link FetchLoader})
     * @param fetch  the fetch paths of the query
     * @param <T>    the entity type
     * @return the rows, with the collections of every fetch path loaded
     */
    <T> List<T> resultListWithFetch(Class<T> type, RenderedQuery query, int offset, Integer limit, QueryHints hints,
                                    FetchPlan fetch) {
        guard();
        List<FetchPath> collections = fetch == null ? List.of() : fetch.collections();
        LazyPlan lazy = hints == null ? null : hints.lazyPlan();
        if (lazy != null) {
            // lazy(path): the EAGER collections that are not lazy are read like fetched ones (ROADMAP D89 stage 2)
            if (fetch != null) lazy.checkFetch(fetch, List.of(type));
            if (!lazy.collections().isEmpty()) {
                java.util.LinkedHashSet<FetchPath> all = new java.util.LinkedHashSet<>(collections);
                all.addAll(lazy.collections());
                collections = List.copyOf(all);
            }
        }
        if (collections.isEmpty()) return resultList(type, query, offset, limit, hints);
        if (limit != null && limit == 0) return List.of();
        List<FetchPath> read = collections;
        return withCollections(em -> select(em, type, query, offset, limit, hints), rows -> rows.get(0),
                (em, rows) -> {
                    for (FetchPath path : read) FetchLoader.load(em, rows, type, path, model, hints);
                });
    }

    /**
     * Runs a rendered query without a result class (selected values, one value or {@code Object[]} per row) and then
     * reads fetched collections of the selected entities (ROADMAP D87 6.4). The EntityManager is chosen as in
     * {@link #resultListWithFetch}: the owner queries run in the persistence context of the main query, so the
     * entities of the rows get their collections before the rows are turned into records.
     *
     * @param query  the HQL and parameters of the main query
     * @param offset rows to skip (0 = none)
     * @param limit  most rows to return, or {@code null} for no limit
     * @param hints  the hints, or null; they go to the owner queries too (see {@link FetchLoader})
     * @param first  gives a selected entity of the (non-empty) rows, or null when no row has one; it is used to check
     *               that the EntityManager keeps the rows
     * @param load   reads the collections of the rows with the given EntityManager
     * @return the rows, with the collections loaded
     */
    List<?> rowsWithFetch(RenderedQuery query, int offset, Integer limit, QueryHints hints,
                          Function<List<?>, Object> first, java.util.function.BiConsumer<EntityManager, List<?>> load) {
        guard();
        if (limit != null && limit == 0) return List.of();
        return withCollections(em -> values(em, query, offset, limit, hints), first, load);
    }

    /**
     * Runs a main query and then its owner queries in one persistence context (D87 6.3).
     *
     * @param main   runs the main query with an EntityManager
     * @param first  an entity of the (non-empty) rows, or null when the rows hold no entity to fill
     * @param load   runs the owner queries with the EntityManager of the main query
     * @param <X>    the row type
     * @return the rows of the main query
     */
    private <X> List<X> withCollections(Function<EntityManager, List<X>> main, Function<? super List<X>, Object> first,
                                        java.util.function.BiConsumer<EntityManager, ? super List<X>> load) {
        guard();
        if (sharedEntityManager != null && SpringBinding.bound(sharedEntityManager)) {
            List<X> rows = main.apply(sharedEntityManager);
            if (rows.isEmpty()) return rows;
            Object entity = first.apply(rows);
            if (entity == null) return rows;                    // no entity to fill
            if (sharedEntityManager.contains(entity)) {
                load.accept(sharedEntityManager, rows);
                return rows;
            }
            // the safety net: this EntityManager did not keep the rows, so the owner queries would not find them
        }
        EntityManager em = factory().createEntityManager();
        try {
            List<X> rows = main.apply(em);
            if (!rows.isEmpty()) load.accept(em, rows);
            return rows;
        } finally {
            em.close();
        }
    }

    /**
     * Runs a rendered select query and returns the rows as a stream that reads them while it is used (ROADMAP D85).
     * With a shared entity manager (Spring), the stream belongs to its transaction. Otherwise a new entity manager is
     * opened and closed when the stream is closed.
     * A Spring shared entity manager with nothing bound to the thread (no transaction, no open-in-view) cannot keep a
     * cursor: this fails with {@code LQL-4056} before the query is created. {@code limit == 0} returns an empty stream
     * first and is not checked.
     *
     * @param type   the entity class, or {@code null} for selected values (one value, or {@code Object[]})
     * @param query  the HQL and parameters
     * @param offset rows to skip (0 = none)
     * @param limit  most rows to return, or {@code null} for no limit
     * @param hints  the hints, or null
     * @param <T>    the row type
     * @return the rows; close the stream after use
     * @throws jakarta.persistence.TransactionRequiredException if a Spring shared entity manager has nothing bound
     */
    @SuppressWarnings("unchecked")
    <T> java.util.stream.Stream<T> resultStream(Class<T> type, RenderedQuery query, int offset, Integer limit, QueryHints hints) {
        guard();
        if (limit != null && limit == 0) return java.util.stream.Stream.empty();
        if (sharedEntityManager != null && !SpringBinding.bound(sharedEntityManager)) {
            // a Spring shared proxy with nothing bound would fail on the first row: fail here, before the cursor is opened
            throw new jakarta.persistence.TransactionRequiredException(LqlMessage.STREAM_NEEDS_TRANSACTION.format());
        }
        boolean own = sharedEntityManager == null;
        EntityManager em = own ? emf.createEntityManager() : sharedEntityManager;
        try {
            jakarta.persistence.Query q = type == null ? em.createQuery(query.hql()) : em.createQuery(query.hql(), type);
            if (hints != null) hints.apply(em, q);
            query.parameters().forEach((k, v) -> bindParameter(q, k, v));
            if (offset > 0) q.setFirstResult(offset);
            if (limit != null) q.setMaxResults(limit);
            java.util.stream.Stream<T> rows = (java.util.stream.Stream<T>) q.getResultStream();
            return own ? rows.onClose(em::close) : rows;
        } catch (RuntimeException e) {
            if (own) em.close();
            throw e;
        }
    }

    /** A condition that is always true: analyzed by {@link #warmUp()}. */
    private static final SelectQuery.Where<Object> WARM_UP = row -> true;

    /**
     * Analyzes a lambda on the first entity and lets Hibernate parse the HQL without running it (ROADMAP D86).
     * A new entity manager is used and closed, also with a shared one, so no query object stays open.
     * Does nothing when the persistence unit has no entity.
     */
    @SuppressWarnings("unchecked")
    void warmUp() {
        Class<Object> type = (Class<Object>) emf.getMetamodel().getEntities().stream()
                .map(jakarta.persistence.metamodel.EntityType::getJavaType)
                .filter(java.util.Objects::nonNull)
                .min(java.util.Comparator.comparing(Class::getName))
                .orElse(null);
        if (type == null) return;
        RenderedQuery query = new SelectQuery<>(type, this).where(WARM_UP).toHql();
        EntityManager em = emf.createEntityManager();
        try {
            em.createQuery(query.hql());
        } finally {
            em.close();
        }
    }

    /**
     * Reads a lambda (no analysis).
     *
     * @param lambda a serializable lambda
     * @return the lambda information with this call's captured values
     */
    static LambdaRef read(Object lambda) {
        return SerializedLambdaExtractor.extract(lambda);
    }

    /**
     * Runs work with an {@link EntityManager}: the shared one, or a new one that is closed afterwards.
     *
     * @param work the work
     * @param <R>  result type
     * @return the result of the work
     */
    <R> R withEntityManager(Function<EntityManager, R> work) {
        guard();
        if (sharedEntityManager != null) return work.apply(sharedEntityManager);
        EntityManager em = emf.createEntityManager();
        try {
            return work.apply(em);
        } finally {
            em.close();
        }
    }
}
