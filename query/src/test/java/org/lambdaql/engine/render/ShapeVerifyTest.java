package org.lambdaql.engine.render;

import org.junit.jupiter.api.Test;
import org.lambdaql.engine.ir.Expr;
import org.lambdaql.engine.sem.HostEvaluator;
import org.lambdaql.query.RenderedQuery;
import org.objectweb.asm.Type;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the verify mode of the HQL shape cache: {@link ShapeVerify#check} compares the rendered query with the query
 * from a template, {@link ShapeVerify#verifyError} compares the errors of a replay and a rendering, and a verify replay
 * of a template computes no captured value.
 */
class ShapeVerifyTest {

    private static Map<String, Object> params(Object... nameValue) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < nameValue.length; i += 2) m.put((String) nameValue[i], nameValue[i + 1]);
        return m;
    }

    private static final String HQL = "select e0 from Order e0 where e0.price > :p1 and e0.name = :p2";

    @Test
    void sameQueryPasses() {
        RenderedQuery slow = new RenderedQuery(HQL, params("p1", 100.0, "p2", null));
        RenderedQuery fast = new RenderedQuery(new String(HQL), params("p1", 100.0, "p2", null));
        assertDoesNotThrow(() -> ShapeVerify.check(slow, fast));
    }

    @Test
    void otherTextFails() {
        RenderedQuery slow = new RenderedQuery(HQL, params("p1", 100.0, "p2", "a"));
        RenderedQuery fast = new RenderedQuery("select e0 from Order e0 where e0.price < :p1 and e0.name = :p2",
                params("p1", 100.0, "p2", "a"));
        AssertionError e = assertThrows(AssertionError.class, () -> ShapeVerify.check(slow, fast));
        assertTrue(e.getMessage().contains(HQL), e.getMessage());
        assertTrue(e.getMessage().contains("e0.price < :p1"), e.getMessage());
        assertTrue(e.getMessage().contains("{p1=100.0, p2=a}"), e.getMessage());
    }

    @Test
    void otherValueFails() {
        RenderedQuery slow = new RenderedQuery(HQL, params("p1", 100.0, "p2", "a"));
        RenderedQuery fast = new RenderedQuery(HQL, params("p1", 200.0, "p2", "a"));
        AssertionError e = assertThrows(AssertionError.class, () -> ShapeVerify.check(slow, fast));
        assertTrue(e.getMessage().contains("{p1=100.0, p2=a}"), e.getMessage());
        assertTrue(e.getMessage().contains("{p1=200.0, p2=a}"), e.getMessage());
        assertTrue(e.getMessage().contains(HQL), e.getMessage());
    }

    @Test
    void otherOrderFails() {
        // equal as maps, but the names are in another order
        RenderedQuery slow = new RenderedQuery(HQL, params("p1", 1, "p2", 2));
        RenderedQuery fast = new RenderedQuery(HQL, params("p2", 2, "p1", 1));
        assertEquals(slow.parameters(), fast.parameters());
        AssertionError e = assertThrows(AssertionError.class, () -> ShapeVerify.check(slow, fast));
        assertTrue(e.getMessage().contains("{p1=1, p2=2}"), e.getMessage());
        assertTrue(e.getMessage().contains("{p2=2, p1=1}"), e.getMessage());
    }

    @Test
    void otherNameOrCountFails() {
        RenderedQuery slow = new RenderedQuery(HQL, params("p1", 1, "p2", 2));
        assertThrows(AssertionError.class,
                () -> ShapeVerify.check(slow, new RenderedQuery(HQL, params("p1", 1, "p3", 2))));
        assertThrows(AssertionError.class,
                () -> ShapeVerify.check(slow, new RenderedQuery(HQL, params("p1", 1))));
        assertThrows(AssertionError.class,
                () -> ShapeVerify.check(slow, new RenderedQuery(HQL, params("p1", 1, "p2", 2, "p3", 3))));
    }

    @Test
    void valueOfAnotherTypeFails() {
        // 2 and 2L print the same, but Hibernate binds them as different types
        RenderedQuery slow = new RenderedQuery(HQL, params("p1", 2L));
        RenderedQuery fast = new RenderedQuery(HQL, params("p1", 2));
        assertThrows(AssertionError.class, () -> ShapeVerify.check(slow, fast));
    }

    @Test
    void templateThatDoesNotFitFails() {
        RenderedQuery slow = new RenderedQuery(HQL, params("p1", 1));
        AssertionError e = assertThrows(AssertionError.class, () -> ShapeVerify.check(slow, null));
        assertTrue(e.getMessage().contains(HQL), e.getMessage());
    }

    @Test
    void hitWhoseRenderingThrowsFails() {
        // the cache would return this query, but rendering the same call throws: the template hides the error
        RenderedQuery hit = new RenderedQuery(HQL, params("p1", 100.0, "p2", "a"));
        IllegalStateException error = new IllegalStateException("rendering error");
        AssertionError e = assertThrows(AssertionError.class, () -> ShapeVerify.verifyHit(hit, () -> {
            throw error;
        }));
        assertSame(error, e.getCause());
        assertTrue(e.getMessage().contains(HQL), e.getMessage());
        assertTrue(e.getMessage().contains("{p1=100.0, p2=a}"), e.getMessage());
        assertTrue(e.getMessage().contains("rendering error"), e.getMessage());
    }

    @Test
    void hitEqualToRenderingIsReturned() {
        RenderedQuery hit = new RenderedQuery(HQL, params("p1", 100.0, "p2", "a"));
        assertSame(hit, ShapeVerify.verifyHit(hit, () -> new RenderedQuery(HQL, params("p1", 100.0, "p2", "a"))));
        // a hit that differs from the rendering still fails, as in check
        assertThrows(AssertionError.class,
                () -> ShapeVerify.verifyHit(hit, () -> new RenderedQuery(HQL, params("p1", 200.0, "p2", "a"))));
    }

    @Test
    void sameErrorAsRenderingIsThrown() {
        // the replay and the rendering fail alike: the error of the replay goes to the caller
        IllegalStateException error = new IllegalStateException("null direction");
        assertSame(error, assertThrows(IllegalStateException.class, () -> ShapeVerify.verifyError(error, () -> {
            throw new IllegalStateException("null direction");
        })));
    }

    @Test
    void otherErrorThanRenderingFails() {
        IllegalStateException error = new IllegalStateException("null direction");
        // another message
        AssertionError message = assertThrows(AssertionError.class, () -> ShapeVerify.verifyError(error, () -> {
            throw new IllegalStateException("null list");
        }));
        assertSame(error, message.getCause());
        assertTrue(message.getMessage().contains("null list"), message.getMessage());
        // another class with the same message
        assertThrows(AssertionError.class, () -> ShapeVerify.verifyError(error, () -> {
            throw new IllegalArgumentException("null direction");
        }));
    }

    @Test
    void errorWhereRenderingGivesAQueryFails() {
        // the template throws, but rendering the same call gives a query: the cache would fail a call that works
        IllegalStateException error = new IllegalStateException("null direction");
        AssertionError e = assertThrows(AssertionError.class,
                () -> ShapeVerify.verifyError(error, () -> new RenderedQuery(HQL, params("p1", 1, "p2", "a"))));
        assertSame(error, e.getCause());
        assertTrue(e.getMessage().contains(HQL), e.getMessage());
        assertTrue(e.getMessage().contains("null direction"), e.getMessage());
    }

    @Test
    void verifyReplayUsesKeptValuesOnly() {
        Expr place = new Expr.Captured(0, Type.INT_TYPE);
        RenderStep.Conversion same = in -> in[0];
        RenderTemplate t = new RenderTemplate("select e0 from Order e0 where e0.qty = :p1",
                List.of(new RenderStep.Eval(0, place), new RenderStep.Bind("p1", same, new int[]{0})), 1);
        Object[] captured = {5};
        HostEvaluator evaluator = new HostEvaluator(getClass().getClassLoader());
        EvalMemo memo = new EvalMemo();
        // the value was not computed by the rendering: computing it now would run its code a second time
        assertThrows(AssertionError.class, () -> t.replay(List.<Object[]>of(captured), memo, evaluator, true));
        memo.put(captured, place, 7);
        assertEquals(Map.of("p1", 7), t.replay(List.<Object[]>of(captured), memo, evaluator, true));
    }

    @Test
    void flagFollowsProperty() {
        // the test tasks set lambdaql.hqlCache.verify=true, so every test checks the cache
        assertEquals(Boolean.getBoolean("lambdaql.hqlCache.verify"), ShapeVerify.HQL_CACHE_VERIFY);
    }
}
