package org.lambdaql.engine.render;

import org.lambdaql.engine.ir.Expr;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Records the steps of one rendering ({@link RenderStep}): which captured values were read, which decisions were made
 * from them, which parameters were bound and which messages were logged, in the order they happened. All renderers of
 * one statement (subqueries included) share one trace.
 *
 * <p>A rendering whose text contains a captured value itself (a literal) cannot be replayed with other values. Then
 * the trace is "poisoned" and must not be kept.
 *
 * <p>Not thread-safe: one trace belongs to one rendering on one thread.
 *
 * <p>Example: {@code new RenderTrace(List.of(captured)).slot(captured, e)} returns 0 and records {@code Eval(0, e)};
 * a second call with the same pair returns 0 again and records nothing.
 */
final class RenderTrace {

    private final List<Object[]> sources;
    private final List<RenderStep> steps = new ArrayList<>();
    private Object[][] slotCaptured = new Object[4][];
    private Expr[] slotExpr = new Expr[4];
    private int slots;
    private boolean poisoned;

    /**
     * Makes an empty trace.
     *
     * <p>Example: {@code new RenderTrace(List.of(where.captured(), sort.captured()))}.
     *
     * @param sources the captured values of the lambdas of the query, in the order of the shape key; a step refers to
     *                them by number
     */
    RenderTrace(List<Object[]> sources) {
        this.sources = sources;
    }

    /**
     * Finds the slot of a captured value. The pair is compared by identity ({@code ==}). A new pair gets the next slot
     * and records an {@link RenderStep.Eval} step.
     *
     * <p>Example: for the first value read, {@code slot(captured, e)} returns 0.
     *
     * @param captured the captured values of the lambda object the value is read from
     * @param e        the place in the lambda
     * @return the slot, or -1 when {@code captured} is not one of the sources (for example keyset values or the rows
     *         of a DML statement); the trace is then poisoned
     */
    int slot(Object[] captured, Expr e) {
        for (int i = 0; i < slots; i++) {
            if (slotCaptured[i] == captured && slotExpr[i] == e) return i;
        }
        int source = -1;
        for (int i = 0; i < sources.size(); i++) {
            if (sources.get(i) == captured) {
                source = i;
                break;
            }
        }
        if (source < 0) {
            poison();
            return -1;
        }
        if (slots == slotExpr.length) {
            slotCaptured = Arrays.copyOf(slotCaptured, slots * 2);
            slotExpr = Arrays.copyOf(slotExpr, slots * 2);
        }
        slotCaptured[slots] = captured;
        slotExpr[slots] = e;
        steps.add(new RenderStep.Eval(source, e));
        return slots++;
    }

    /**
     * Records a decision.
     *
     * <p>Example: {@code decide(in -> in[0] == null, new int[] {0}, false)}.
     *
     * @param fn      the decision
     * @param slots   the slots of its input values
     * @param outcome what {@code fn} returned
     */
    void decide(RenderStep.Decision fn, int[] slots, Object outcome) {
        steps.add(new RenderStep.Decide(fn, slots, outcome));
    }

    /**
     * Records a bind parameter made from captured values.
     *
     * <p>Example: {@code bind("p1", in -> in[0], new int[] {0})}.
     *
     * @param name  the parameter name without the colon
     * @param fn    the conversion to the bound value
     * @param slots the slots of its input values
     */
    void bind(String name, RenderStep.Conversion fn, int[] slots) {
        steps.add(new RenderStep.Bind(name, fn, slots));
    }

    /**
     * Records a log message.
     *
     * <p>Example: {@code log(LogKind.SQL_MEANING, "e0.customer <> :p1", false)}.
     *
     * @param kind        which message
     * @param text        the condition text in the message
     * @param autoUnboxed for {@link RenderStep.LogKind#NULL_CAPTURED}: the null came through automatic unboxing
     */
    void log(RenderStep.LogKind kind, String text, boolean autoUnboxed) {
        steps.add(new RenderStep.Log(kind, text, autoUnboxed));
    }

    /**
     * Marks this rendering as not replayable: a captured value went into the text, or a value was read or bound
     * outside the traced steps.
     *
     * <p>Example: a {@code BigDecimal} with more than 10 decimals is written as a literal, so the trace is poisoned.
     */
    void poison() {
        poisoned = true;
    }

    /**
     * Tells whether this rendering must not be replayed.
     *
     * <p>Example: {@code false} for {@code o.getId() == id}; {@code true} after {@link #poison()}.
     *
     * @return {@code true} after {@link #poison()}
     */
    boolean poisoned() {
        return poisoned;
    }

    /**
     * Returns the recorded steps in order.
     *
     * <p>Example: {@code [Eval(0, id), Decide(isNull, [0], false), Bind("p1", convert, [0])]}.
     *
     * @return the steps (the live list; do not change it)
     */
    List<RenderStep> steps() {
        return steps;
    }

    /**
     * Returns the number of slots, that is the number of {@link RenderStep.Eval} steps.
     *
     * <p>Example: 1 for {@code o.getId() == id}.
     *
     * @return the number of slots
     */
    int slots() {
        return slots;
    }
}
