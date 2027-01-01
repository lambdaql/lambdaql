package org.lambdaql.engine.render;

import org.junit.jupiter.api.Test;
import org.lambdaql.engine.ir.Expr;
import org.objectweb.asm.Type;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the trace of one rendering of the HQL shape cache: a value read gets one slot per pair of captured values
 * and place, the steps keep their order, and a value from outside the sources poisons the trace.
 */
class RenderTraceTest {

    private static final Expr A = new Expr.Captured(0, Type.INT_TYPE);
    private static final Expr B = new Expr.Captured(1, Type.INT_TYPE);

    @Test
    void samePairKeepsItsSlot() {
        Object[] where = {1, 2};
        Object[] sort = {3};
        RenderTrace t = new RenderTrace(List.of(where, sort));
        assertEquals(0, t.slot(where, A));
        assertEquals(1, t.slot(sort, A));                  // same place, other lambda object
        assertEquals(2, t.slot(where, B));
        assertEquals(0, t.slot(where, A));                 // read again: no new slot, no new step
        assertEquals(3, t.slots());
        assertEquals(List.of(new RenderStep.Eval(0, A), new RenderStep.Eval(1, A), new RenderStep.Eval(0, B)), t.steps());
        assertFalse(t.poisoned());
    }

    @Test
    void equalButOtherCapturedArrayIsAnotherPair() {
        // pairs are compared by identity: an equal array of another lambda object is not the same source
        Object[] first = {1};
        Object[] second = {1};
        RenderTrace t = new RenderTrace(List.of(first, second));
        assertEquals(0, t.slot(first, A));
        assertEquals(1, t.slot(second, A));
        assertEquals(List.of(new RenderStep.Eval(0, A), new RenderStep.Eval(1, A)), t.steps());
    }

    @Test
    void valueFromOutsideTheSourcesPoisons() {
        // keyset values or the rows of a DML statement are not captured values of the query's lambdas
        RenderTrace t = new RenderTrace(List.<Object[]>of(new Object[]{1}));
        assertEquals(-1, t.slot(new Object[]{1}, A));
        assertTrue(t.poisoned());
        assertEquals(List.of(), t.steps());
    }

    @Test
    void stepsKeepTheirOrder() {
        Object[] where = {null};
        RenderTrace t = new RenderTrace(List.<Object[]>of(where));
        RenderStep.Decision isNull = in -> in[0] == null;
        RenderStep.Conversion same = in -> in[0];
        int s = t.slot(where, A);
        t.log(RenderStep.LogKind.NULL_CAPTURED, "e0.price = null", true);
        t.decide(isNull, new int[]{s}, true);
        t.bind("p1", same, new int[]{s});
        List<RenderStep> steps = t.steps();
        assertEquals(4, steps.size());
        assertEquals(new RenderStep.Eval(0, A), steps.get(0));
        assertEquals(new RenderStep.Log(RenderStep.LogKind.NULL_CAPTURED, "e0.price = null", true), steps.get(1));
        RenderStep.Decide d = assertInstanceOf(RenderStep.Decide.class, steps.get(2));
        assertSame(isNull, d.fn());
        assertArrayEquals(new int[]{0}, d.slots());
        assertEquals(true, d.outcome());
        RenderStep.Bind b = assertInstanceOf(RenderStep.Bind.class, steps.get(3));
        assertEquals("p1", b.name());
        assertSame(same, b.fn());
        assertArrayEquals(new int[]{0}, b.slots());
    }

    @Test
    void manySlotsGrow() {
        // the slot arrays start with room for 4 and grow
        Object[] where = new Object[10];
        RenderTrace t = new RenderTrace(List.<Object[]>of(where));
        Expr[] places = new Expr[10];
        for (int i = 0; i < places.length; i++) {
            places[i] = new Expr.Captured(i, Type.INT_TYPE);
            assertEquals(i, t.slot(where, places[i]));
        }
        for (int i = 0; i < places.length; i++) assertEquals(i, t.slot(where, places[i]));
        assertEquals(10, t.slots());
    }

    @Test
    void poisonIsSticky() {
        RenderTrace t = new RenderTrace(List.of());
        t.poison();
        t.poison();
        assertTrue(t.poisoned());
    }
}
