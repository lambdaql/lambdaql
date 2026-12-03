package org.lambdaql.spring;

import jakarta.persistence.EntityManager;
import org.lambdaql.i18n.LqlMessage;
import org.lambdaql.query.Assign;
import org.lambdaql.query.AssignEach;
import org.lambdaql.query.DeleteQuery;
import org.lambdaql.query.InsertQuery;
import org.lambdaql.query.OrderedSelectQuery;
import org.lambdaql.query.QueryBuilder;
import org.lambdaql.query.SelectQuery;
import org.lambdaql.query.SelectQuery.Where;
import org.lambdaql.query.SortSpec;
import org.lambdaql.query.UpdateQuery;
import org.lambdaql.query.UpsertQuery;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.KeysetScrollPosition;
import org.springframework.data.domain.OffsetScrollPosition;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.query.FluentQuery;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;
import org.springframework.data.domain.Window;
import org.springframework.data.domain.Sort;
import org.springframework.data.repository.core.RepositoryMethodContext;
import org.springframework.data.repository.core.support.RepositoryMetadataAccess;
import org.springframework.data.support.PageableExecutionUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.Optional;
import java.util.SequencedSet;

/**
 * The implementation of {@link LambdaQlExecutor}. You do not use this class directly:
 * Spring Data finds it through {@code META-INF/spring.factories} and uses it for every repository
 * that extends {@link LambdaQlExecutor} (ROADMAP SD2).
 * <p>
 * One object is shared by all repositories. The entity type of the current repository comes from
 * {@link RepositoryMethodContext}, which Spring Data fills because this class implements
 * {@link RepositoryMetadataAccess} (ROADMAP SD5).
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/java/org/lambdaql/spring/sample/MemberRepository.java">MemberRepository</a>):
 * {@snippet class="org.lambdaql.spring.sample.MemberRepository" region="repository"}
 *
 * @param <T> the entity type
 */
public class LambdaQlExecutorImpl<T> implements LambdaQlExecutor<T>, RepositoryMetadataAccess {

    private final QueryBuilder qb;
    private final EntityManager entityManager;

    /**
     * Creates the executor. Spring Data calls this with its shared, transaction-bound {@link EntityManager}.
     * The class must have only one constructor (ROADMAP SD2).
     *
     * @param entityManager the shared entity manager
     */
    public LambdaQlExecutorImpl(EntityManager entityManager) {
        this.qb = new QueryBuilder(entityManager);
        this.entityManager = entityManager;
    }

    /** The outside sort policy of this persistence unit (ROADMAP D43). */
    private org.lambdaql.query.SortPolicy sortPolicy() {
        return org.lambdaql.query.SortPolicy.effective(entityManager.getEntityManagerFactory());
    }

    @SuppressWarnings("unchecked")
    private Class<T> domainType() {
        return (Class<T>) RepositoryMethodContext.getContext().getMetadata().getDomainType();
    }

    /** {@inheritDoc} */
    @Override
    public SelectQuery<T> query() {
        return qb.from(domainType());
    }

    /** {@inheritDoc} */
    @Override
    public <E> SelectQuery<E> from(Class<E> type) {
        return qb.from(type);
    }

    /** {@inheritDoc} */
    @Override
    public List<T> findAll(Where<T> where) {
        return query().where(where).toList();
    }

    /** {@inheritDoc} */
    @Override
    public List<T> findAll(Where<T> where, SortSpec<T> sort) {
        return query().where(where).orderBy(sort).toList();
    }

    /** {@inheritDoc} */
    @Override
    public List<T> findAll(Where<T> where, Sort sort) {
        Class<T> type = domainType();
        SelectQuery<T> q = qb.from(type).where(where);
        return sort.isSorted() ? q.orderBy(SpringSorts.toSpec(type, sortPolicy(), sort)).toList() : q.toList();
    }

    /** {@inheritDoc} */
    @Override
    public Slice<T> findSlice(Where<T> where, Pageable pageable) {
        Class<T> type = domainType();
        SelectQuery<T> base = rows(type, where);
        if (pageable.isUnpaged()) {
            List<T> all = pageable.getSort().isSorted()
                    ? base.orderBy(SpringSorts.toSpec(type, sortPolicy(), pageable.getSort())).toList()
                    : base.toList();
            return new SliceImpl<>(all, pageable, false);
        }
        if (pageable.getOffset() > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("page offset is too large: " + pageable.getOffset());
        }
        int size = pageable.getPageSize();
        OrderedSelectQuery<T> page = pageable.getSort().isSorted()
                ? base.orderBy(SpringSorts.toSpec(type, sortPolicy(), pageable.getSort()))
                : base.limit(size + 1);
        List<T> rows = page.limit(size + 1).offset((int) pageable.getOffset()).toList();
        boolean hasNext = rows.size() > size;
        return new SliceImpl<>(hasNext ? List.copyOf(rows.subList(0, size)) : rows, pageable, hasNext);
    }

    /** {@inheritDoc} */
    @Override
    public Window<T> findScroll(Where<T> where, Sort sort, int limit, ScrollPosition position) {
        if (limit < 1) throw new IllegalArgumentException("limit must be 1 or more: " + limit);
        Class<T> type = domainType();
        SelectQuery<T> base = rows(type, where);
        if (position instanceof OffsetScrollPosition offset) {
            long start = offset.isInitial() ? 0 : offset.getOffset() + 1;
            if (start > Integer.MAX_VALUE) throw new IllegalArgumentException("scroll offset is too large: " + start);
            OrderedSelectQuery<T> q = sort.isSorted()
                    ? base.orderBy(SpringSorts.toSpec(type, sortPolicy(), sort))
                    : base.limit(limit + 1);
            List<T> rows = q.limit(limit + 1).offset((int) start).toList();
            return Window.from(rows.size() > limit ? List.copyOf(rows.subList(0, limit)) : rows,
                    OffsetScrollPosition.positionFunction(start), rows.size() > limit);
        }
        KeysetScrollPosition keyset = (KeysetScrollPosition) position;
        String id = idName(type);
        // the keys: the sort properties, then the id when the sort does not contain it (D83)
        List<String> names = new ArrayList<>();
        sort.forEach(o -> names.add(o.getProperty()));
        boolean hasId = names.stream().anyMatch(n -> !sortPolicy().isAlias(type, n) && SpringDataPaths.dotPath(n, type).equals(id));
        if (id != null && !hasId) names.add(id);
        OrderedSelectQuery<T> q = base.orderBy(sort.isSorted()
                ? SpringSorts.toSpec(type, sortPolicy(), sort)
                : SortSpec.ofPath(type, id, org.lambdaql.query.Direction.ASC));
        if (!keyset.isInitial()) {
            Object[] values = new Object[names.size()];
            for (int i = 0; i < names.size(); i++) {
                if (!keyset.getKeys().containsKey(names.get(i))) {
                    throw new IllegalArgumentException(LqlMessage.KEYSET_POSITION_KEY_MISSING.format(names.get(i), keyset.getKeys().keySet()));
                }
                values[i] = keyset.getKeys().get(names.get(i));
            }
            q = keyset.scrollsBackward() ? q.beforeKeys(values) : q.afterKeys(values);
        }
        List<T> rows = q.limit(limit + 1).toList();
        boolean more = rows.size() > limit;
        // a backward window keeps the rows next to the position: the last ones in the sort order
        List<T> content = !more ? rows : keyset.scrollsBackward()
                ? List.copyOf(rows.subList(rows.size() - limit, rows.size())) : List.copyOf(rows.subList(0, limit));
        ScrollPosition.Direction direction = keyset.getDirection();
        return Window.from(content, i -> ScrollPosition.of(keysOf(type, content.get(i), names), direction), more);
    }

    /** The window size used when no limit is given: every row (one more is read to find the end). */
    static final int ALL_ROWS = Integer.MAX_VALUE - 1;

    /** {@inheritDoc} */
    @Override
    public Window<T> findScroll(Where<T> where, ScrollPosition position) {
        return findScroll(where, Sort.unsorted(), ALL_ROWS, position);
    }

    /** {@inheritDoc} */
    @Override
    public Window<T> findScroll(Where<T> where, int limit, ScrollPosition position) {
        return findScroll(where, Sort.unsorted(), limit, position);
    }

    /** {@inheritDoc} */
    @Override
    public Window<T> findScroll(Where<T> where, Sort sort, ScrollPosition position) {
        return findScroll(where, sort, ALL_ROWS, position);
    }

    /** {@inheritDoc} */
    @Override
    public Stream<T> findStream(Where<T> where) {
        return query().where(where).toStream();
    }

    /** {@inheritDoc} */
    @Override
    public Stream<T> findStream() {
        return query().toStream();
    }

    /** {@inheritDoc} */
    @Override
    public Stream<T> findStream(Sort sort) {
        return findStream(null, sort);
    }

    /** {@inheritDoc} */
    @Override
    public Stream<T> findStream(Where<T> where, Sort sort) {
        Class<T> type = domainType();
        SelectQuery<T> base = rows(type, where);
        return sort.isSorted() ? base.orderBy(SpringSorts.toSpec(type, sortPolicy(), sort)).toStream() : base.toStream();
    }

    /** {@inheritDoc} */
    @Override
    public <R> R findBy(Where<T> where, Function<? super FluentQuery.FetchableFluentQuery<T>, R> query) {
        return query.apply(new LambdaQlFluentQuery<>(this, java.util.Objects.requireNonNull(where, "where"), Sort.unsorted(), null));
    }

    /** {@inheritDoc} */
    @Override
    public <R> R findBy(Function<? super FluentQuery.FetchableFluentQuery<T>, R> query) {
        return query.apply(new LambdaQlFluentQuery<>(this, null, Sort.unsorted(), null));
    }

    /** {@inheritDoc} */
    @Override
    public Slice<T> findSlice(Pageable pageable) {
        return findSlice(null, pageable);
    }

    /** {@inheritDoc} */
    @Override
    public Window<T> findScroll(ScrollPosition position) {
        return findScroll(null, Sort.unsorted(), ALL_ROWS, position);
    }

    /** {@inheritDoc} */
    @Override
    public Window<T> findScroll(int limit, ScrollPosition position) {
        return findScroll(null, Sort.unsorted(), limit, position);
    }

    /** {@inheritDoc} */
    @Override
    public Window<T> findScroll(Sort sort, ScrollPosition position) {
        return findScroll(null, sort, ALL_ROWS, position);
    }

    /** {@inheritDoc} */
    @Override
    public Window<T> findScroll(Sort sort, int limit, ScrollPosition position) {
        return findScroll(null, sort, limit, position);
    }

    /**
     * The rows of the repository entity with a condition, or all rows when {@code where} is null (the overloads
     * without a condition).
     *
     * @param type  the entity class
     * @param where the condition, or null
     * @return the query
     */
    SelectQuery<T> rows(Class<T> type, Where<T> where) {
        SelectQuery<T> q = qb.from(type);
        return where == null ? q : q.where(where);
    }

    /** The count for {@link LambdaQlFluentQuery}; all rows when {@code where} is null. */
    long countRows(Where<T> where) {
        return rows(domainType(), where).count();
    }

    /** The exists check for {@link LambdaQlFluentQuery}; any row when {@code where} is null. */
    boolean existsRows(Where<T> where) {
        return rows(domainType(), where).exists();
    }

    /**
     * Reads all rows (or at most {@code limit}) in the order of a Spring sort, for {@link LambdaQlFluentQuery}.
     *
     * @param where the condition
     * @param sort  the sort; may be unsorted
     * @param limit most rows, or null
     * @return the query to run
     */
    OrderedSelectQuery<T> ordered(Where<T> where, Sort sort, Integer limit) {
        Class<T> type = domainType();
        SelectQuery<T> base = rows(type, where);
        OrderedSelectQuery<T> q = sort.isSorted()
                ? base.orderBy(SpringSorts.toSpec(type, sortPolicy(), sort))
                : base.offset(0);           // no sort: no order by (D73), and no paging unless limit is given
        return limit == null ? q : q.limit(limit);
    }

    /** The name of the single {@code @Id} of an entity, or null for a composite id. */
    private String idName(Class<T> type) {
        var entity = entityManager.getMetamodel().entity(type);
        if (!entity.hasSingleIdAttribute()) return null;
        return entity.getId(entity.getIdType().getJavaType()).getName();
    }

    /**
     * Reads the keys of a row for a keyset scroll position: each sort property (a path such as {@code team.name}) and
     * the id. A missing association gives NULL.
     *
     * @throws IllegalArgumentException if a property is an alias of the sort policy: its value is not a property of the
     *                                  row ({@code LQL-4051})
     */
    private Map<String, Object> keysOf(Class<T> type, T row, List<String> names) {
        Map<String, Object> keys = new LinkedHashMap<>();
        for (String name : names) {
            if (sortPolicy().isAlias(type, name)) {
                throw new IllegalArgumentException(LqlMessage.KEYSET_KEY_NOT_READABLE.format(name));
            }
            Object v = row;
            for (String step : SpringDataPaths.dotPath(name, type).split("\\.")) {
                if (v == null) break;
                v = new BeanWrapperImpl(v).getPropertyValue(step);
            }
            keys.put(name, v);
        }
        return keys;
    }

    /** {@inheritDoc} */
    @Override
    public Page<T> findAll(Where<T> where, Pageable pageable) {
        Class<T> type = domainType();
        SelectQuery<T> base = qb.from(type).where(where);
        if (pageable.isUnpaged()) {
            List<T> all = pageable.getSort().isSorted()
                    ? base.orderBy(SpringSorts.toSpec(type, sortPolicy(), pageable.getSort())).toList()
                    : base.toList();
            return new PageImpl<>(all, pageable, all.size());
        }
        if (pageable.getOffset() > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("page offset is too large: " + pageable.getOffset());
        }
        OrderedSelectQuery<T> page = pageable.getSort().isSorted()
                ? base.orderBy(SpringSorts.toSpec(type, sortPolicy(), pageable.getSort()))
                : base.limit(pageable.getPageSize());
        List<T> content = page.limit(pageable.getPageSize()).offset((int) pageable.getOffset()).toList();
        return PageableExecutionUtils.getPage(content, pageable, base::count);
    }

    /** {@inheritDoc} */
    @Override
    public SequencedSet<T> findSet(Where<T> where) {
        return query().where(where).toSet();
    }

    /** {@inheritDoc} */
    @Override
    public SequencedSet<T> findSet(Where<T> where, SortSpec<T> sort) {
        return query().where(where).orderBy(sort).toSet();
    }

    /** {@inheritDoc} */
    @Override
    public SequencedSet<T> findSet(Where<T> where, Sort sort) {
        Class<T> type = domainType();
        SelectQuery<T> q = qb.from(type).where(where);
        return sort.isSorted() ? q.orderBy(SpringSorts.toSpec(type, sortPolicy(), sort)).toSet() : q.toSet();
    }

    /** {@inheritDoc} */
    @Override
    public Optional<T> findFirst(Where<T> where) {
        return query().where(where).first();
    }

    /** {@inheritDoc} */
    @Override
    public Optional<T> findFirst(Where<T> where, SortSpec<T> sort) {
        return query().where(where).orderBy(sort).first();
    }

    /** {@inheritDoc} */
    @Override
    public Optional<T> findFirst(Where<T> where, Sort sort) {
        Class<T> type = domainType();
        SelectQuery<T> q = qb.from(type).where(where);
        return sort.isSorted() ? q.orderBy(SpringSorts.toSpec(type, sortPolicy(), sort)).first() : q.first();
    }

    /** {@inheritDoc} */
    @Override
    public Optional<T> findOne(Where<T> where) {
        return query().where(where).one();
    }

    /** {@inheritDoc} */
    @Override
    public long count(Where<T> where) {
        return query().where(where).count();
    }

    /** {@inheritDoc} */
    @Override
    public boolean exists(Where<T> where) {
        return query().where(where).exists();
    }

    /** {@inheritDoc} */
    @Override
    public UpdateQuery<T> updateQuery() {
        return qb.update(domainType());
    }

    /** {@inheritDoc} */
    @Override
    public DeleteQuery<T> deleteQuery() {
        return qb.delete(domainType());
    }

    /** {@inheritDoc} */
    @Override
    public InsertQuery<T> insertQuery() {
        return qb.insert(domainType());
    }

    /** {@inheritDoc} */
    @Override
    public UpsertQuery<T> upsertQuery() {
        return qb.upsert(domainType());
    }

    /** {@inheritDoc} */
    @Override
    public int deleteAll(Where<T> where) {
        return deleteQuery().where(where).execute();
    }

    /** {@inheritDoc} */
    @Override
    public int deleteOne(Where<T> where) {
        return deleteQuery().where(where).executeOne();
    }

    /** {@inheritDoc} */
    @Override
    public int updateAll(Where<T> where, Assign<T> set) {
        return updateQuery().set(set).where(where).execute();
    }

    /** {@inheritDoc} */
    @Override
    public int updateOne(Where<T> where, Assign<T> set) {
        return updateQuery().set(set).where(where).executeOne();
    }

    /** {@inheritDoc} */
    @Override
    public int insertOne(Assign<T> values) {
        return insertQuery().values(values).execute();
    }

    /** {@inheritDoc} */
    @Override
    public <L> int insertAll(Collection<L> rows, AssignEach<T, L> values) {
        return insertQuery().values(rows, values).execute();
    }

    /** {@inheritDoc} */
    @Override
    public int upsertOne(Assign<T> values) {
        return upsertQuery().values(values).execute();
    }

    /** {@inheritDoc} */
    @Override
    public <L> int upsertAll(Collection<L> rows, AssignEach<T, L> values) {
        return upsertQuery().values(rows, values).execute();
    }
}
