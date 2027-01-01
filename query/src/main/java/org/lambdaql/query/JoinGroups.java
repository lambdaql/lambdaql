package org.lambdaql.query;

import org.lambdaql.engine.render.HqlRenderer;
import org.lambdaql.engine.sem.SelectReader;
import org.lambdaql.i18n.LqlMessage;

import java.util.ArrayList;
import java.util.List;

/**
 * The group keys and group conditions of a query with explicit joins (ROADMAP D95). The typed steps
 * ({@link GroupedJoinQuery} and the same class for 3 to 10 entities) give their lambdas to this class.
 *
 * <p>Example: {@code join.groupBy((o, c) -> c.getName()).select((o, c) -> new Stat(c.getName(), Agg.count()))} gives
 * {@code select e1.name, count(*) from Order e0 join Customer e1 on ... group by e1.name}.
 */
final class JoinGroups {

    private final SelectQuery<?> base;
    private final List<HqlRenderer.JoinBound> joins;
    private final List<Class<?>> roots;
    private final HqlRenderer.ValueBound keys;
    private final List<HqlRenderer.Bound> havings = new ArrayList<>();

    /**
     * Reads the group keys.
     *
     * @param base   the query before the grouping, with its conditions, hints and fetch paths
     * @param joins  the joins in order
     * @param roots  the entity class of each lambda parameter
     * @param clause the key lambda
     * @throws org.lambdaql.exception.TranslationException {@code LQL-3079} after {@code distinct()}: the join repeats rows
     *                                           before the grouping, and {@code select distinct} works after it
     */
    JoinGroups(SelectQuery<?> base, List<HqlRenderer.JoinBound> joins, List<Class<?>> roots, Object clause) {
        var ref = QueryContext.read(clause);
        if (base.isDistinct()) throw LqlMessage.GROUP_AFTER_DISTINCT.exceptionAt(ref.describe());
        this.base = base;
        this.joins = List.copyOf(joins);
        this.roots = List.copyOf(roots);
        this.keys = new HqlRenderer.ValueBound(base.context().analyzeGroupKeys(ref, this.roots), ref.capturedArgs(), ref.lambdaClass());
    }

    /**
     * Adds a condition on groups.
     *
     * @param condition the condition lambda; {@code Agg} calls are allowed
     */
    void having(Object condition) {
        var ref = QueryContext.read(condition);
        havings.add(new HqlRenderer.Bound(base.context().analyzeHaving(ref, roots), ref.capturedArgs(), ref.lambdaClass()));
    }

    /**
     * Makes the value query of the groups.
     *
     * @param clause the select lambda
     * @param <R>    the value type
     * @return the value query
     */
    <R> ValueQuery<R> select(Object clause) {
        var ref = QueryContext.read(clause);
        var selected = base.context().selected(ref, roots);
        SelectReader.checkGrouping(selected.projection().columns(), keys.exprs(),
                havings.stream().map(HqlRenderer.Bound::pred).toList(), ref::describe);
        return new ValueQuery<R>(base.entityClass(), base.context(), base.wheres(), selected, ref.capturedArgs(),
                ref.classLoader(), keys, havings, List.of(), null, 0)
                .withJoins(joins).withHints(base.hints()).withFetch(base.fetchPlan());
    }
}
