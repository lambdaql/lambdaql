package org.lambdaql.engine.render;

import org.lambdaql.engine.ir.Expr;
import org.lambdaql.engine.sem.HostEvaluator;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * The HQL text of one rendering and the steps that led to it ({@link RenderStep}), for the HQL shape cache. A later
 * call with the same shape ({@link ShapeKey}) replays the steps with its own captured values: it computes the values,
 * checks that every decision has the same outcome, and makes the parameters. When all decisions agree, the text is the
 * same and is used as is. When one decision differs, the template does not fit and the renderer tries the next
 * template or renders the query.
 *
 * <p>The replay gives the same result as rendering: the same parameter names and values in the same order, the same
 * error at the same point (a decision or conversion throws it), the same log messages, and each captured value is
 * computed once per call (the values go into the renderer's memo, so a render after a failed replay does not compute
 * them again).
 *
 * <p>Immutable and safe to share between threads.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/HqlShapeCacheTest.java">HqlShapeCacheTest</a>):
 * {@snippet class="org.lambdaql.query.HqlShapeCacheTest" region="shape-cache"}
 * The first call keeps the text {@code select e0 from Order e0 where e0.price > :p1} with the steps
 * {@code [Eval(0, min), Decide(isNull, false), Bind(p1, convert)]}; the second call replays them with 200.0.
 */
public final class RenderTemplate {

    private final String hql;
    private final RenderStep[] steps;
    private final int slots;
    /** For each step: the place of its value in the parameters for a {@link RenderStep.Bind}, -1 for a check only. */
    private final int[] bindAt;
    private final String[] names;

    /**
     * Makes a template.
     *
     * <p>Example: {@code new RenderTemplate("select e0 from Order e0 where e0.price > :p1", trace.steps(), 1)}.
     *
     * @param hql   the HQL text of the rendering
     * @param steps the steps in order; a {@link RenderStep.Bind} with a null name only runs its conversion (for the
     *              errors it throws) and binds nothing: its parameter was removed again while rendering
     *              ({@link #settle})
     * @param slots the number of value slots, that is the number of {@link RenderStep.Eval} steps
     */
    RenderTemplate(String hql, List<RenderStep> steps, int slots) {
        this.hql = hql;
        this.steps = withoutRepeats(steps).toArray(new RenderStep[0]);
        this.slots = slots;
        this.bindAt = new int[this.steps.length];
        List<String> bound = new ArrayList<>();
        for (int i = 0; i < this.steps.length; i++) {
            bindAt[i] = -1;
            if (this.steps[i] instanceof RenderStep.Bind b && b.name() != null) {
                bindAt[i] = bound.size();
                bound.add(b.name());
            }
        }
        this.names = bound.toArray(new String[0]);
    }

    /**
     * Drops a pure decision ({@link RenderStep.PureDecision}) that repeats an earlier one: the same {@code fn} object on
     * the same slots with the same outcome, and no {@link RenderStep.Eval} between the two. A pure decision reads only
     * its input values, and the slots keep the same values until the next Eval, so the repeat gives the same outcome as
     * the first one, or the first one already failed. Other decisions may run user code (an id getter, {@code equals})
     * and are always kept. The renderer asks some questions twice, for example whether a value is null in
     * {@code o.getId() == id}; the replay asks once.
     *
     * <p>Example: {@code [Eval(0), Decide(isNull, [0], false), Decide(isNull, [0], false), Bind(p1, [0])]} gives
     * {@code [Eval(0), Decide(isNull, [0], false), Bind(p1, [0])]}.
     *
     * @param steps the recorded steps
     * @return the steps without the repeats
     */
    static List<RenderStep> withoutRepeats(List<RenderStep> steps) {
        List<RenderStep> out = new ArrayList<>(steps.size());
        int sinceEval = 0;                                  // the first step in out after the last Eval
        for (RenderStep s : steps) {
            if (s instanceof RenderStep.Eval) {
                out.add(s);
                sinceEval = out.size();
                continue;
            }
            if (s instanceof RenderStep.Decide d && d.fn() instanceof RenderStep.PureDecision && repeats(out, sinceEval, d)) continue;
            out.add(s);
        }
        return out;
    }

    /** Whether a decision is already among {@code out[from..]}. */
    private static boolean repeats(List<RenderStep> out, int from, RenderStep.Decide d) {
        for (int k = from; k < out.size(); k++) {
            if (out.get(k) instanceof RenderStep.Decide e && e.fn() == d.fn() && java.util.Arrays.equals(e.slots(), d.slots())
                    && Objects.equals(e.outcome(), d.outcome())) return true;
        }
        return false;
    }

    /**
     * Returns the HQL text. Every hit returns the same {@code String} instance, so Hibernate's query plan cache finds it
     * without computing its hash again.
     *
     * <p>Example: {@code select e0 from Order e0 where e0.price > :p1}.
     *
     * @return the text
     */
    public String hql() {
        return hql;
    }

    /**
     * Tells whether another template has the same text and the same steps (the same decisions with the same outcomes,
     * the same parameters). Two threads that render the same new variant at the same time make two such templates;
     * only one is kept. Not public API.
     *
     * <p>Example: two renderings of {@code byPrice(100.0)} and {@code byPrice(300.0)} give the same template.
     *
     * @param other the other template
     * @return {@code true} when both fit the same calls
     */
    public boolean sameAs(RenderTemplate other) {
        if (other == this) return true;
        if (!hql.equals(other.hql) || steps.length != other.steps.length || slots != other.slots) return false;
        for (int i = 0; i < steps.length; i++) {
            boolean same = switch (steps[i]) {
                case RenderStep.Eval e -> other.steps[i] instanceof RenderStep.Eval o && o.source() == e.source() && o.expr() == e.expr();
                case RenderStep.Decide d -> other.steps[i] instanceof RenderStep.Decide o && Objects.equals(o.outcome(), d.outcome())
                        && java.util.Arrays.equals(o.slots(), d.slots());
                case RenderStep.Bind b -> other.steps[i] instanceof RenderStep.Bind o && Objects.equals(o.name(), b.name())
                        && java.util.Arrays.equals(o.slots(), b.slots());
                case RenderStep.Log l -> l.equals(other.steps[i]);
            };
            if (!same) return false;
        }
        return true;
    }

    /**
     * Finds the bind steps whose parameter is in the final parameters of a rendering, and makes the other bind steps
     * "check only" (null name). A condition part that Java runs before a deciding part is rendered only to find its
     * errors; its parameters are removed again, and the next parameter gets the same name ({@code checkRunnable}).
     *
     * <p>Parameters are only added at the end ({@code p<size + 1>}) and only removed from the end, so a bind of
     * {@code pK} is still there at the end when no later bind has a number up to {@code K} and {@code K} is at most
     * the final count.
     *
     * <p>Example: for {@code o.getPrice() > min || min == null} with {@code min = null}, the steps bind {@code p1} while
     * checking {@code o.getPrice() > min}, and the final parameters are empty: the bind becomes check only.
     *
     * @param steps the recorded steps
     * @param names the parameter names of the rendering, in order
     * @return the steps with the removed binds as check only, or {@code null} when the binds that stay are not exactly
     *         {@code names} (then the rendering is not kept)
     */
    static List<RenderStep> settle(List<RenderStep> steps, List<String> names) {
        boolean[] live = new boolean[steps.size()];
        int limit = names.size();
        for (int i = steps.size() - 1; i >= 0; i--) {
            if (!(steps.get(i) instanceof RenderStep.Bind b)) continue;
            int k = number(b.name());
            if (k < 0) return null;
            live[i] = k <= limit;
            limit = Math.min(limit, k - 1);
        }
        List<RenderStep> out = new ArrayList<>(steps.size());
        List<String> kept = new ArrayList<>(names.size());
        for (int i = 0; i < steps.size(); i++) {
            RenderStep s = steps.get(i);
            if (s instanceof RenderStep.Bind b) {
                if (live[i]) {
                    kept.add(b.name());
                } else {
                    s = new RenderStep.Bind(null, b.fn(), b.slots());
                }
            }
            out.add(s);
        }
        return kept.equals(names) ? out : null;
    }

    /** The number of a parameter name {@code pN}, or -1 for another name. */
    private static int number(String name) {
        if (name == null || name.length() < 2 || name.charAt(0) != 'p') return -1;
        try {
            return Integer.parseInt(name, 1, name.length(), 10);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * Replays the steps with the captured values of this call.
     *
     * <p>Example: the template of {@code byPrice(100.0)} replayed for {@code byPrice(200.0)} gives {@code {p1=200.0}};
     * replayed for {@code byPrice(null)} it gives {@code null}, because the value is null now (another decision).
     *
     * @param sources   the captured values of the lambdas of this call, in the order of the shape key
     * @param memo      the values computed so far in this call; a computed value is added, and a kept one is used
     * @param evaluator computes captured values
     * @return the parameters in order, or {@code null} when a decision has another outcome (the template does not fit)
     * @throws RuntimeException the error of a value, decision or conversion, the same one the renderer throws at the
     *                          same point; the log messages before it are written first
     */
    Map<String, Object> replay(List<Object[]> sources, EvalMemo memo, HostEvaluator evaluator) {
        return replay(sources, memo, evaluator, false);
    }

    /**
     * Replays the steps, as {@link #replay(List, EvalMemo, HostEvaluator)}, or checks a template in verify mode
     * ({@link ShapeVerify}).
     *
     * <p>In verify mode the replay runs right after the rendering of the same call: it writes no log message (the
     * rendering wrote them), and it computes no captured value. Every value must already be in the memo; a missing one
     * means the rendering did not read it through the memo, and computing it here would run its code a second time.
     *
     * <p>Example: {@code t.replay(shape.sources(), evaluated, evaluator, true)} right after {@code t} was recorded gives
     * the parameters of the rendering.
     *
     * @param sources   the captured values of the lambdas of this call, in the order of the shape key
     * @param memo      the values computed so far in this call
     * @param evaluator computes captured values (constants only, in verify mode)
     * @param verify    {@code true} for verify mode
     * @return the parameters in order, or {@code null} when a decision has another outcome
     * @throws AssertionError in verify mode, when a captured value is not in the memo
     */
    Map<String, Object> replay(List<Object[]> sources, EvalMemo memo, HostEvaluator evaluator, boolean verify) {
        Object[] slot = new Object[slots];
        Object[] values = new Object[names.length];
        Object[] one = null;                                // the input array of one value, used again by each step
        int filled = 0;
        int i = 0;
        try {
            for (; i < steps.length; i++) {
                switch (steps[i]) {
                    case RenderStep.Eval e -> slot[filled++] = eval(sources.get(e.source()), e.expr(), memo, evaluator, verify);
                    case RenderStep.Decide d -> {
                        int[] at = d.slots();
                        Object[] in = at.length == 1 ? (one = one(one, slot[at[0]])) : inputs(slot, at);
                        if (!Objects.equals(d.fn().decide(in), d.outcome())) return null;
                    }
                    case RenderStep.Bind b -> {
                        int[] at = b.slots();
                        Object v = b.fn().convert(at.length == 1 ? (one = one(one, slot[at[0]])) : inputs(slot, at));
                        if (bindAt[i] >= 0) values[bindAt[i]] = v;
                    }
                    case RenderStep.Log l -> {
                        // written when the replay ends: a template that does not fit writes nothing
                    }
                }
            }
        } catch (RuntimeException | Error ex) {
            if (!verify) logs(i);
            throw ex;
        }
        if (!verify) logs(steps.length);
        return new Params(names, values);
    }

    /**
     * Computes one captured value, or takes it from the memo (a constant is not kept, as the renderer does).
     * In verify mode a value that is not kept is an error: it is not computed again.
     */
    private static Object eval(Object[] captured, Expr e, EvalMemo memo, HostEvaluator evaluator, boolean verify) {
        if (e instanceof Expr.Const) return evaluator.eval(e, captured);
        Object known = memo.get(captured, e);
        if (known != EvalMemo.NONE) return known;
        if (verify) throw new AssertionError("HQL shape cache: the template reads a captured value that the rendering did"
                + " not keep, so it would be computed again: " + e);
        Object v = evaluator.eval(e, captured);
        memo.put(captured, e, v);
        return v;
    }

    /**
     * The input array of a step with one value. A decision or conversion must not keep its input array
     * ({@link RenderStep.Decision}), so one array serves every such step of a replay.
     */
    private static Object[] one(Object[] reuse, Object value) {
        Object[] in = reuse != null ? reuse : new Object[1];
        in[0] = value;
        return in;
    }

    /** The input values of a step: the values of its slots, in order. */
    private static Object[] inputs(Object[] slot, int[] slots) {
        Object[] in = new Object[slots.length];
        for (int k = 0; k < slots.length; k++) in[k] = slot[slots[k]];
        return in;
    }

    /** Writes the log messages of the steps before {@code end}, as the renderer wrote them. */
    private void logs(int end) {
        for (int k = 0; k < end; k++) {
            if (steps[k] instanceof RenderStep.Log l) {
                switch (l.kind()) {
                    case NULL_CAPTURED -> HqlRenderer.logNullCaptured(l.text(), l.autoUnboxed());
                    case SQL_MEANING -> HqlRenderer.logSqlMeaning(l.text());
                }
            }
        }
    }

    /**
     * The parameters of a replay: names and values in two arrays, in order. Read-only; values may be null.
     *
     * <p>Example: {@code new Params(new String[] {"p1"}, new Object[] {200.0})} is {@code {p1=200.0}}.
     */
    private static final class Params extends AbstractMap<String, Object> {
        private final String[] names;
        private final Object[] values;

        Params(String[] names, Object[] values) {
            this.names = names;
            this.values = values;
        }

        @Override
        public int size() {
            return names.length;
        }

        @Override
        public boolean containsKey(Object key) {
            return indexOf(key) >= 0;
        }

        @Override
        public Object get(Object key) {
            int i = indexOf(key);
            return i < 0 ? null : values[i];
        }

        /** The place of a name, or -1. A template has few parameters, so a loop is enough. */
        private int indexOf(Object key) {
            for (int i = 0; i < names.length; i++) {
                if (names[i].equals(key)) return i;
            }
            return -1;
        }

        @Override
        public void forEach(BiConsumer<? super String, ? super Object> action) {
            for (int i = 0; i < names.length; i++) action.accept(names[i], values[i]);
        }

        @Override
        public Set<Entry<String, Object>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<Entry<String, Object>> iterator() {
                    return new Iterator<>() {
                        private int next;

                        @Override
                        public boolean hasNext() {
                            return next < names.length;
                        }

                        @Override
                        public Entry<String, Object> next() {
                            if (next >= names.length) throw new NoSuchElementException();
                            int i = next++;
                            return new SimpleImmutableEntry<>(names[i], values[i]);
                        }
                    };
                }

                @Override
                public int size() {
                    return names.length;
                }
            };
        }
    }
}
