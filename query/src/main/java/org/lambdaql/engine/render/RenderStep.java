package org.lambdaql.engine.render;

import org.lambdaql.engine.ir.Expr;

/**
 * One step the renderer took while it wrote a query, as recorded by {@link RenderTrace}. The HQL text depends only on
 * the shape of the query and on the results of the decisions made from captured values. So a later call with the same
 * shape can run the same steps again: compute the values, check that every decision gives the same result, and bind
 * the new values, without rendering the text again.
 *
 * <p>Steps refer to values by slot number. A slot holds the value of one place in one lambda object; an {@link Eval}
 * step fills it.
 *
 * <p>Example: {@code o.getId() == id} with {@code id = 7L} records {@code Eval(0, id)}, {@code Decide(isNull, [0], false)}
 * and {@code Bind("p1", convert, [0])}.
 */
sealed interface RenderStep {

    /**
     * Computes a captured value and keeps it in the next slot.
     *
     * <p>Example: {@code Eval(0, minPrice)} computes {@code minPrice} from the captured values of the first lambda.
     *
     * @param source the number of the captured values in the list given to {@link RenderTrace#RenderTrace}
     * @param expr   the place in the lambda (the node itself)
     */
    record Eval(int source, Expr expr) implements RenderStep {
    }

    /**
     * A decision made from captured values. A later call must get the same outcome, or the recorded text does not fit.
     *
     * <p>Example: {@code Decide(isNull, [0], false)}: the value in slot 0 was not null.
     *
     * @param fn      the decision; it uses only fixed information (operators, types, nodes, the entity model)
     * @param slots   the slots of the input values, in the order of {@code fn}'s input array
     * @param outcome what {@code fn} returned (a {@code Boolean}, an enum value or a {@code Direction})
     */
    record Decide(Decision fn, int[] slots, Object outcome) implements RenderStep {
    }

    /**
     * A bind parameter whose value is made from captured values.
     *
     * <p>Example: {@code Bind("p1", like, [0])} binds {@code Ki%} as {@code p1} for {@code startsWith(p)} with
     * {@code p = "Ki"}.
     *
     * @param name  the parameter name without the colon, for example {@code p1}
     * @param fn    the conversion from the input values to the bound value; it uses only fixed information
     * @param slots the slots of the input values, in the order of {@code fn}'s input array
     */
    record Bind(String name, Conversion fn, int[] slots) implements RenderStep {
    }

    /**
     * A log message written while rendering, so a later call writes the same message.
     *
     * <p>Example: {@code Log(NULL_CAPTURED, "e0.name = :p1", false)} is the WARN for a comparison with a null value.
     *
     * @param kind        which message
     * @param text        the condition text in the message
     * @param autoUnboxed for {@link LogKind#NULL_CAPTURED}: {@code true} when the null came through automatic unboxing
     *                    (logged at DEBUG instead of WARN); {@code false} for other kinds
     */
    record Log(LogKind kind, String text, boolean autoUnboxed) implements RenderStep {
    }

    /**
     * Decides something from input values. It must not keep or read per-call state (captured values, parameter
     * numbers), and must not keep the input array (a replay fills the same array again for the next step); it may
     * throw the same error the renderer throws for a bad value.
     *
     * <p>Example: {@code in -> in[0] == null}.
     */
    @FunctionalInterface
    interface Decision {
        /**
         * Makes the decision.
         *
         * @param in the input values, in slot order
         * @return the outcome; compared with {@code equals} on a later call
         */
        Object decide(Object[] in);
    }

    /**
     * A decision that depends only on its input values themselves: it calls no method of a value that could run user
     * code or read state that may change (an entity getter, {@code equals}, a collection). A replay asks a repeated
     * pure decision once ({@link RenderTemplate#withoutRepeats}).
     *
     * <p>Example: {@code in -> in[0] == null}.
     */
    @FunctionalInterface
    interface PureDecision extends Decision {
    }

    /**
     * Makes a bound value from input values. It must not keep or read per-call state (captured values, parameter
     * numbers), and must not keep or return the input array (a replay fills the same array again for the next step);
     * it may throw the same error the renderer throws for a bad value.
     *
     * <p>Example: {@code in -> in[0] + "%"} for a prefix match.
     */
    @FunctionalInterface
    interface Conversion {
        /**
         * Makes the value to bind.
         *
         * @param in the input values, in slot order
         * @return the value to bind, may be null
         */
        Object convert(Object[] in);
    }

    /** The kinds of log messages the renderer writes while rendering. */
    enum LogKind {
        /** A comparison with a null captured value (LQL-4045, D48), at WARN or DEBUG. */
        NULL_CAPTURED,
        /** A condition with the SQL NULL meaning (D48), at DEBUG once per text. */
        SQL_MEANING
    }
}
