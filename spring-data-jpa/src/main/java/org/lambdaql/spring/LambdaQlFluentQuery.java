package org.lambdaql.spring;

import jakarta.persistence.NonUniqueResultException;
import org.lambdaql.i18n.LqlMessage;
import org.lambdaql.query.SelectQuery.Where;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Window;
import org.springframework.data.repository.query.FluentQuery;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Spring Data's {@link FluentQuery.FetchableFluentQuery} for {@link LambdaQlExecutor#findBy} (ROADMAP D85).
 * Each {@code sortBy} or {@code limit} makes a new object; the condition is the lambda given to {@code findBy}, or
 * none for {@code findBy(query)}.
 * The work is done by the executor methods: {@code page} by {@code findAll(where, pageable)}, {@code slice} by
 * {@code findSlice}, {@code scroll} by {@code findScroll} and {@code stream} by {@code findStream}.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/java/org/lambdaql/spring/ExecutorTest.java">ExecutorTest</a>):
 * {@snippet class="org.lambdaql.spring.ExecutorTest" region="find-by"}
 *
 * @param <T> the entity type
 */
final class LambdaQlFluentQuery<T> implements FluentQuery.FetchableFluentQuery<T> {

    private final LambdaQlExecutorImpl<T> executor;
    private final Where<T> where;
    private final Sort sort;
    private final Integer limit;

    /**
     * Creates the query.
     *
     * @param executor the executor of the repository
     * @param where    the condition, or null for all rows
     * @param sort     the sort so far
     * @param limit    the most rows, or null
     */
    LambdaQlFluentQuery(LambdaQlExecutorImpl<T> executor, Where<T> where, Sort sort, Integer limit) {
        this.executor = executor;
        this.where = where;
        this.sort = sort;
        this.limit = limit;
    }

    /**
     * Adds a sort after the sort so far, as in Spring Data.
     *
     * @param sort the sort to add
     * @return a new query
     */
    @Override
    public FetchableFluentQuery<T> sortBy(Sort sort) {
        return new LambdaQlFluentQuery<>(executor, where, this.sort.and(sort), limit);
    }

    /**
     * Sets the most rows for {@code all}, {@code stream} and {@code scroll}.
     *
     * @param limit the most rows (0 or more)
     * @return a new query
     * @throws IllegalArgumentException if {@code limit} is negative
     */
    @Override
    public FetchableFluentQuery<T> limit(int limit) {
        if (limit < 0) throw new IllegalArgumentException(LqlMessage.LIMIT_NEGATIVE.format(limit));
        return new LambdaQlFluentQuery<>(executor, where, sort, limit);
    }

    /**
     * Not supported: a result type other than the entity.
     *
     * @throws UnsupportedOperationException always ({@code LQL-4054})
     */
    @Override
    public <R> FetchableFluentQuery<R> as(Class<R> resultType) {
        throw new UnsupportedOperationException(LqlMessage.FLUENT_PROJECTION_UNSUPPORTED.format("as"));
    }

    /**
     * Not supported: reading only some properties.
     *
     * @throws UnsupportedOperationException always ({@code LQL-4054})
     */
    @Override
    public FetchableFluentQuery<T> project(Collection<String> properties) {
        throw new UnsupportedOperationException(LqlMessage.FLUENT_PROJECTION_UNSUPPORTED.format("project"));
    }

    /**
     * Returns the only row, or null.
     *
     * @return the row, or null if no row matches
     * @throws NonUniqueResultException if two or more rows match (Spring turns it into
     *                                  {@code IncorrectResultSizeDataAccessException} through a repository)
     */
    @Override
    public T oneValue() {
        List<T> rows = executor.ordered(where, sort, 2).toList();
        if (rows.size() > 1) throw new NonUniqueResultException(LqlMessage.MORE_THAN_ONE_ROW.format("findBy(...).one()"));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    /**
     * Returns the first row in the sort order, or null.
     *
     * @return the row, or null if no row matches
     */
    @Override
    public T firstValue() {
        return executor.ordered(where, sort, 1).first().orElse(null);
    }

    /**
     * Returns the rows in the sort order (at most {@code limit}).
     *
     * @return the rows
     */
    @Override
    public List<T> all() {
        return executor.ordered(where, sort, limit).toList();
    }

    /**
     * Returns a window from a scroll position, with at most {@code limit} rows (all rows without a limit).
     *
     * @param position the position to scroll from
     * @return the window
     */
    @Override
    public Window<T> scroll(ScrollPosition position) {
        int size = limit == null || limit == 0 ? LambdaQlExecutorImpl.ALL_ROWS : limit;
        return executor.findScroll(where, sort, size, position);
    }

    /**
     * Returns one page; the sort is the sort of this query, then the sort of the {@code Pageable}.
     *
     * @param pageable the page number and size
     * @return the page
     */
    @Override
    public Page<T> page(Pageable pageable) {
        return executor.findAll(where, withSort(pageable));
    }

    /**
     * Returns one slice; the sort is the sort of this query, then the sort of the {@code Pageable}.
     *
     * @param pageable the page number and size
     * @return the slice
     */
    @Override
    public Slice<T> slice(Pageable pageable) {
        return executor.findSlice(where, withSort(pageable));
    }

    /**
     * Returns the rows as a stream (at most {@code limit}); close it after use, inside a transaction.
     *
     * @return the rows in order
     */
    @Override
    public Stream<T> stream() {
        return executor.ordered(where, sort, limit).toStream();
    }

    /**
     * Counts the rows that match (the sort and limit are not used).
     *
     * @return the count
     */
    @Override
    public long count() {
        return executor.countRows(where);
    }

    /**
     * Checks if any row matches.
     *
     * @return {@code true} if a row matches
     */
    @Override
    public boolean exists() {
        return executor.existsRows(where);
    }

    /**
     * Returns the first row in the sort order.
     *
     * @return the row, or empty
     */
    @Override
    public Optional<T> first() {
        return Optional.ofNullable(firstValue());
    }

    /**
     * Returns the only row.
     *
     * @return the row, or empty
     */
    @Override
    public Optional<T> one() {
        return Optional.ofNullable(oneValue());
    }

    private Pageable withSort(Pageable pageable) {
        if (pageable.isUnpaged() || sort.isUnsorted()) {
            return pageable.isUnpaged() && sort.isSorted() ? Pageable.unpaged(sort) : pageable;
        }
        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort.and(pageable.getSort()));
    }
}
