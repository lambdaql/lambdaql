package org.lambdaql.engine.render;

import java.util.List;

/**
 * Where the renderer keeps the HQL of earlier calls, by query shape (the HQL shape cache). A query with the same
 * shape and captured values that lead to the same decisions gets the kept text, and only its parameters are made
 * again ({@link RenderTemplate}). Give it to a renderer with {@link HqlRenderer#withShapeCache}.
 *
 * <p>The entries of a query are kept under the class of its first lambda (the anchor), so they go away with that
 * class. A shape keeps at most 4 templates (one per set of decisions), and one anchor class keeps at most 64 shapes.
 *
 * <p>Implementations must be safe for many threads (also virtual threads): no lock while a template is looked up or
 * added.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/HqlShapeCacheTest.java">HqlShapeCacheTest</a>):
 * {@snippet class="org.lambdaql.query.HqlShapeCacheTest" region="shape-cache"}
 */
public interface ShapeCache {

    /** The most templates kept for one shape. */
    int MAX_TEMPLATES = 4;

    /**
     * The most shapes kept under one anchor lambda class. A loop such as
     * {@code for (String w : words) q = q.where(o -> o.getName().contains(w))} makes a new shape for each number of
     * words, all with the same lambda class; without a limit they would stay as long as the class.
     */
    int MAX_SHAPES = 64;

    /**
     * Returns the templates kept for a shape, the oldest first.
     *
     * <p>Example: after one call of {@code byPrice(100.0)}, the list has one template.
     *
     * @param anchor the class of the first lambda of the query
     * @param key    the shape of the query
     * @return the templates; an empty list when there is none (never null)
     */
    List<RenderTemplate> templates(Class<?> anchor, ShapeKey key);

    /**
     * Keeps a template for a shape. Does nothing when the shape already has {@link #MAX_TEMPLATES} templates, or has a
     * template with the same text and the same decisions.
     *
     * <p>Example: the first call of {@code byPrice(100.0)} adds its template.
     *
     * @param anchor   the class of the first lambda of the query
     * @param key      the shape of the query
     * @param template the template made by this call
     */
    void add(Class<?> anchor, ShapeKey key, RenderTemplate template);

    /**
     * Tells whether a new shape can still be kept under an anchor class: fewer than {@link #MAX_SHAPES} shapes are kept
     * there. The renderer asks this before it records a call of a shape that has no template yet; when the answer is
     * {@code false} it renders the call without recording it. {@link #add} checks the limit again, so the answer is only
     * a hint. The default gives {@code true}.
     *
     * <p>Example: after calls of {@code for (String w : words) q = q.where(o -> o.getName().contains(w))} with 1, 2 ...
     * 64 words, {@code hasRoom} gives {@code false} for that lambda class, and the call with 65 words is rendered
     * without the cache.
     *
     * @param anchor the class of the first lambda of the query
     * @return {@code true} when a new shape may be kept under {@code anchor}
     */
    default boolean hasRoom(Class<?> anchor) {
        return true;
    }

    /**
     * Tells that a call used a kept template. For counting only; the default does nothing. Not public API.
     *
     * <p>Example: the second call of {@code byPrice(200.0)} calls this once.
     */
    default void hit() {
    }

    /**
     * Tells that a call of a cacheable shape found no fitting template and was rendered. For counting only; the default
     * does nothing. Not public API.
     *
     * <p>Example: the first call of {@code byPrice(100.0)} calls this once.
     */
    default void miss() {
    }
}
