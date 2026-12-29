package org.lambdaql.bench;

import org.lambdaql.engine.load.SerializedLambdaExtractor;
import org.lambdaql.query.RenderedQuery;
import org.lambdaql.query.SelectQuery;
import org.openjdk.jmh.annotations.*;

import java.util.concurrent.TimeUnit;

/**
 * What lambdaQL adds to every call before Hibernate gets the HQL, by the number of conditions ANDed with one
 * association condition (the shape of a search screen). No database round trip.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
public class RenderCostBenchmark {

    /** Conditions on the order's own columns. */
    @Param({"0", "2", "4", "8", "10", "12", "13"})
    public int conditions;

    /** The same conditions without the association condition: no join to plan. */
    @Benchmark
    public RenderedQuery own(BenchDatabase db) {
        return add(db.qb.from(BenchOrder.class).where(o -> o.getNote() != null)).toHql();
    }

    /** One association condition: the join planner runs. */
    @Benchmark
    public RenderedQuery association(BenchDatabase db) {
        String name = "c7";
        return add(db.qb.from(BenchOrder.class).where(o -> o.getCustomer().getName().equals(name))).toHql();
    }

    /** Different conditions: the planner treats equal ones as one. */
    private SelectQuery<BenchOrder> add(SelectQuery<BenchOrder> q) {
        if (conditions > 0) q = q.where(o -> o.getPrice() != 0.5);
        if (conditions > 1) q = q.where(o -> o.getPrice() != 1.5);
        if (conditions > 2) q = q.where(o -> o.getPrice() != 2.5);
        if (conditions > 3) q = q.where(o -> o.getPrice() != 3.5);
        if (conditions > 4) q = q.where(o -> o.getPrice() != 4.5);
        if (conditions > 5) q = q.where(o -> o.getPrice() != 5.5);
        if (conditions > 6) q = q.where(o -> o.getPrice() != 6.5);
        if (conditions > 7) q = q.where(o -> o.getPrice() != 7.5);
        if (conditions > 8) q = q.where(o -> o.getPrice() != 8.5);
        if (conditions > 9) q = q.where(o -> o.getPrice() != 9.5);
        if (conditions > 10) q = q.where(o -> o.getPrice() != 10.5);
        if (conditions > 11) q = q.where(o -> o.getPrice() != 11.5);
        if (conditions > 12) q = q.where(o -> o.getPrice() != 12.5);
        return q;
    }

    /** Only the read of the lambda object (its class and captured values), on every call. */
    @Benchmark
    public Object extractOnly() {
        double v = conditions;
        org.lambdaql.query.SelectQuery.Where<BenchOrder> w = o -> o.getPrice() > v;
        return SerializedLambdaExtractor.extract(w);
    }

    /** The query object with one condition, not rendered. */
    @Benchmark
    public Object buildOnly(BenchDatabase db) {
        double v = conditions;
        return db.qb.from(BenchOrder.class).where(o -> o.getPrice() > v);
    }
}
