package org.lambdaql.engine.render;

import org.junit.jupiter.api.Test;
import org.lambdaql.engine.ir.Expr;
import org.lambdaql.engine.sem.HostEvaluator;
import org.objectweb.asm.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Tests for the replay of a template of the HQL shape cache: repeated decisions are asked once, and the input array
 * that the one-value steps share gives each step its own value.
 */
class RenderTemplateTest {

    private static final Expr A = new Expr.Captured(0, Type.INT_TYPE);
    private static final Expr B = new Expr.Captured(1, Type.INT_TYPE);
    private static final RenderStep.PureDecision IS_NULL = in -> in[0] == null;

    @Test
    void repeatedDecisionIsDropped() {
        List<RenderStep> steps = List.of(new RenderStep.Eval(0, A),
                new RenderStep.Decide(IS_NULL, new int[]{0}, false),
                new RenderStep.Decide(IS_NULL, new int[]{0}, false),
                new RenderStep.Bind("p1", in -> in[0], new int[]{0}));
        List<RenderStep> kept = RenderTemplate.withoutRepeats(steps);
        assertEquals(List.of(steps.get(0), steps.get(1), steps.get(3)), kept);
    }

    @Test
    void decisionAfterAnEvalIsKept() {
        // a value computed in between runs lambda code, which may change what the first decision read
        List<RenderStep> steps = List.of(new RenderStep.Eval(0, A),
                new RenderStep.Decide(IS_NULL, new int[]{0}, false),
                new RenderStep.Eval(0, B),
                new RenderStep.Decide(IS_NULL, new int[]{0}, false));
        assertEquals(steps, RenderTemplate.withoutRepeats(steps));
    }

    @Test
    void otherDecisionsAreKept() {
        RenderStep.Decision other = in -> in[0] == null;
        List<RenderStep> steps = List.of(new RenderStep.Eval(0, A), new RenderStep.Eval(0, B),
                new RenderStep.Decide(IS_NULL, new int[]{0}, false),
                new RenderStep.Decide(IS_NULL, new int[]{1}, false),        // other slot
                new RenderStep.Decide(other, new int[]{0}, false));         // other function
        assertEquals(steps, RenderTemplate.withoutRepeats(steps));
    }

    @Test
    void repeatedDecisionThatIsNotPureIsKept() {
        // it may run user code (an id getter, equals), so asking twice can differ
        RenderStep.Decision getter = in -> in[0] == null;
        List<RenderStep> steps = List.of(new RenderStep.Eval(0, A),
                new RenderStep.Decide(getter, new int[]{0}, false),
                new RenderStep.Decide(getter, new int[]{0}, false));
        assertEquals(steps, RenderTemplate.withoutRepeats(steps));
    }

    @Test
    void droppedRepeatStillFailsOnTheFirstDecision() {
        AtomicInteger asked = new AtomicInteger();
        RenderStep.PureDecision counted = in -> {
            asked.incrementAndGet();
            return in[0] == null;
        };
        RenderTemplate t = new RenderTemplate("select e0 from Order e0 where e0.qty = :p1", List.of(
                new RenderStep.Eval(0, A),
                new RenderStep.Decide(counted, new int[]{0}, false),
                new RenderStep.Decide(counted, new int[]{0}, false),
                new RenderStep.Bind("p1", in -> in[0], new int[]{0})), 1);
        HostEvaluator evaluator = new HostEvaluator(getClass().getClassLoader());
        assertEquals(Map.of("p1", 7), t.replay(List.<Object[]>of(new Object[]{7}), new EvalMemo(), evaluator));
        assertEquals(1, asked.get());
        assertNull(t.replay(List.<Object[]>of(new Object[]{null}), new EvalMemo(), evaluator));
    }

    @Test
    void sharedInputArrayGivesEachStepItsValue() {
        List<Object[]> seen = new ArrayList<>();
        RenderTemplate t = new RenderTemplate("select e0 from Order e0 where e0.qty = :p1 and e0.id = :p2", List.of(
                new RenderStep.Eval(0, A),
                new RenderStep.Eval(0, B),
                new RenderStep.Bind("p1", in -> in[0], new int[]{0}),
                new RenderStep.Decide(in -> {
                    seen.add(in.clone());
                    return in[0] == null;
                }, new int[]{1}, false),
                new RenderStep.Bind("p2", in -> in[0], new int[]{1})), 2);
        Map<String, Object> p = t.replay(List.<Object[]>of(new Object[]{7, 8}), new EvalMemo(),
                new HostEvaluator(getClass().getClassLoader()));
        assertEquals(List.of("p1", "p2"), new ArrayList<>(p.keySet()));
        assertEquals(List.of(7, 8), new ArrayList<>(p.values()));
        assertEquals(8, seen.get(0)[0]);
    }
}
