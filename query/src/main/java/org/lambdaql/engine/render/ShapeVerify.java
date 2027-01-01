package org.lambdaql.engine.render;

import org.lambdaql.query.RenderedQuery;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * The verify mode of the HQL shape cache (spec 7.1): each query that the cache touches is also checked against a
 * normal rendering. Turn it on with the system property {@code lambdaql.hqlCache.verify=true}; the test tasks always
 * turn it on, so the whole test suite runs the fast path and compares it with the slow path.
 *
 * <ul>
 *   <li>After a template is recorded, it is replayed at once with the same captured values. Most tests run a query
 *       once, so without this the fast path would almost never run in the tests.</li>
 *   <li>When a template fits (a hit), the query is also rendered without the cache.</li>
 * </ul>
 * In both cases the two results must have the same HQL text and the same parameters (names, order and values), or an
 * {@link AssertionError} is thrown. The check writes no log message and computes no captured value a second time (the
 * values come from the memo of the call).
 *
 * <p>When a hit throws (a captured value, decision or conversion fails), the query is rendered too, and the rendering
 * must throw an error of the same class with the same message ({@link #verifyError}). Only the value that failed is
 * computed a second time, because a failed value is not kept in the memo.
 *
 * <p>Example: {@code ./gradlew test} runs with {@code -Dlambdaql.hqlCache.verify=true}; a template that gives
 * {@code e0.price < :p1} where the rendering gives {@code e0.price > :p1} fails the test that ran the query.
 */
final class ShapeVerify {

    /**
     * {@code true} when the system property {@code lambdaql.hqlCache.verify} is {@code true}. Read once when the class
     * loads. It lives here and not in {@code QueryContext}, because the fields of {@code QueryContext} are
     * package-private to {@code org.lambdaql.query} and the renderer cannot read them.
     */
    static final boolean HQL_CACHE_VERIFY = Boolean.getBoolean("lambdaql.hqlCache.verify");

    /**
     * Stands for a replay that threw, in verify mode: the renderer returns it instead of a query, and keeps the error
     * until it is compared with the rendering ({@link #verifyError}). Compared by identity only; never handed out.
     */
    static final RenderedQuery THREW = new RenderedQuery("", Map.of());

    private ShapeVerify() {
    }

    /**
     * Checks that the query from a template is the same as the rendered query: the same HQL text, the same parameter
     * names in the same order, and equal values ({@link Objects#deepEquals}, so a {@code Long} 2 and an
     * {@code Integer} 2 differ).
     *
     * <p>Example: {@code check(new RenderedQuery("... > :p1", {p1=100.0}), new RenderedQuery("... > :p1", {p1=200.0}))}
     * throws, and the message shows both texts and both parameter maps.
     *
     * @param slow the query rendered without the cache
     * @param fast the query made from the template, or {@code null} when the template did not fit the call that
     *             recorded it
     * @throws AssertionError when the two differ; the message has both HQL texts and both parameter maps
     */
    static void check(RenderedQuery slow, RenderedQuery fast) {
        if (fast == null) {
            throw new AssertionError("HQL shape cache: the new template does not fit the call that made it\n"
                    + "  rendered HQL:        " + slow.hql() + "\n"
                    + "  rendered parameters: " + slow.parameters());
        }
        String problem = !slow.hql().equals(fast.hql()) ? "other HQL"
                : !names(slow.parameters()).equals(names(fast.parameters())) ? "other parameter names or order"
                : otherValue(slow.parameters(), fast.parameters());
        if (problem == null) return;
        throw new AssertionError("HQL shape cache: the template gives " + problem + " than rendering\n"
                + "  rendered HQL:        " + slow.hql() + "\n"
                + "  template HQL:        " + fast.hql() + "\n"
                + "  rendered parameters: " + slow.parameters() + "\n"
                + "  template parameters: " + fast.parameters());
    }

    /**
     * Checks a hit: renders the call without the cache and compares it with the query from the template
     * ({@link #check}). The rendering must not throw either, because the hit did not throw: an error there means the
     * template hides an error that rendering gives, so it becomes an {@link AssertionError} with the error as cause.
     * Without this, a test that expects the error would pass in verify mode, while the cache returns a query without
     * the error.
     *
     * <p>Example: {@code verifyHit(hit, () -> render("1", root, wheres, List.of(), false, false))} in
     * {@code HqlRenderer.exists}.
     *
     * @param hit  the query from the template
     * @param slow renders the same call without the cache (no log message, no captured value computed again)
     * @return {@code hit}
     * @throws AssertionError when the rendering throws, or gives another query; the message has the template HQL and
     *                        its parameters
     */
    static RenderedQuery verifyHit(RenderedQuery hit, Supplier<RenderedQuery> slow) {
        RenderedQuery rendered;
        try {
            rendered = slow.get();
        } catch (RuntimeException e) {
            throw new AssertionError("HQL shape cache: rendering throws where the template did not\n"
                    + "  template HQL:        " + hit.hql() + "\n"
                    + "  template parameters: " + hit.parameters() + "\n"
                    + "  rendering error:     " + e, e);
        }
        check(rendered, hit);
        return hit;
    }

    /**
     * Checks a hit that threw: renders the call without the cache, which must throw an error of the same class with
     * the same message. Then the error of the replay is thrown, so the caller gets the error the cache gives.
     *
     * <p>Example: a template of {@code orderBy(o -> sort(o.getPrice(), dir))} replayed with {@code dir = null} throws
     * LQL-4004; rendering the same call throws LQL-4004 too, so {@code verifyError} throws the error of the replay.
     *
     * @param error the error of the replay
     * @param slow  renders the same call without the cache (no log message)
     * @return never returns normally
     * @throws RuntimeException {@code error}, when the rendering throws the same error
     * @throws AssertionError   when the rendering does not throw, or throws another error; the error of the replay is
     *                          the cause
     */
    static RenderedQuery verifyError(RuntimeException error, Supplier<RenderedQuery> slow) {
        RenderedQuery rendered;
        try {
            rendered = slow.get();
        } catch (RuntimeException e) {
            if (e.getClass() == error.getClass() && Objects.equals(e.getMessage(), error.getMessage())) throw error;
            throw new AssertionError("HQL shape cache: the template throws another error than rendering\n"
                    + "  template error:  " + error + "\n"
                    + "  rendering error: " + e, error);
        }
        throw new AssertionError("HQL shape cache: the template throws where rendering does not\n"
                + "  template error:      " + error + "\n"
                + "  rendered HQL:        " + rendered.hql() + "\n"
                + "  rendered parameters: " + rendered.parameters(), error);
    }

    /** The parameter names in order. */
    private static List<String> names(Map<String, Object> parameters) {
        return new ArrayList<>(parameters.keySet());
    }

    /** A text naming the first parameter whose values differ, or {@code null} when all are equal. */
    private static String otherValue(Map<String, Object> slow, Map<String, Object> fast) {
        for (Map.Entry<String, Object> e : slow.entrySet()) {
            Object a = e.getValue();
            Object b = fast.get(e.getKey());
            if (!Objects.deepEquals(a, b) || (a != null && b != null && a.getClass() != b.getClass())) {
                return "another value for " + e.getKey();
            }
        }
        return null;
    }
}
