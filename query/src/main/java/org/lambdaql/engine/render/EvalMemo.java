package org.lambdaql.engine.render;

import org.lambdaql.engine.ir.Expr;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * The captured values computed so far while one statement is rendered, by the captured values of a lambda object and
 * the place in the lambda (the node itself). All renderers of one statement share one memo.
 *
 * <p>Keys are compared by identity ({@code ==}). A statement usually has one to three lambda objects and a few places,
 * so the memo looks them up in small arrays. Past {@link #SMALL} entries it moves to an {@link IdentityHashMap}, so a
 * batch insert of many rows (one lambda object per row) does not search a long array.
 *
 * <p>Nothing is made before the first value is kept. Before this memo, each render made two identity hash maps and
 * asked the JVM for the identity hash of a new array, about 1.5% of a byId query's time and 7.6% of its allocation
 * (profile, 2027-01-01).
 *
 * <p>Example: {@code memo.get(captured, e)} returns {@link #NONE} until {@code memo.put(captured, e, v)} is called.
 */
final class EvalMemo {

    /** Returned by {@link #get} when no value is kept. A kept value may be null. */
    static final Object NONE = new Object();

    /** The most entries kept in arrays before moving to a hash map. */
    static final int SMALL = 8;

    private Object[][] keys;        // captured values of each lambda object, up to SMALL
    private Places[] places;
    private int size;
    private Map<Object[], Places> many;

    /**
     * Gets a kept value.
     *
     * @param captured the captured values of the lambda object
     * @param e        the place in the lambda
     * @return the value (may be null), or {@link #NONE} when it is not kept
     */
    Object get(Object[] captured, Expr e) {
        Places p = find(captured);
        return p == null ? NONE : p.get(e);
    }

    /**
     * Keeps a value.
     *
     * @param captured the captured values of the lambda object
     * @param e        the place in the lambda
     * @param v        the value, may be null
     */
    void put(Object[] captured, Expr e, Object v) {
        Places p = find(captured);
        if (p == null) p = add(captured);
        p.put(e, v);
    }

    private Places find(Object[] captured) {
        if (many != null) return many.get(captured);
        for (int i = 0; i < size; i++) {
            if (keys[i] == captured) return places[i];
        }
        return null;
    }

    private Places add(Object[] captured) {
        Places made = new Places();
        if (many != null) {
            many.put(captured, made);
        } else if (size == SMALL) {
            many = new IdentityHashMap<>();
            for (int i = 0; i < size; i++) many.put(keys[i], places[i]);
            many.put(captured, made);
            keys = null;
            places = null;
        } else {
            if (keys == null) {
                keys = new Object[SMALL][];
                places = new Places[SMALL];
            }
            keys[size] = captured;
            places[size++] = made;
        }
        return made;
    }

    /** The values of one lambda object, by place. */
    private static final class Places {
        private Expr[] keys;
        private Object[] values;
        private int size;
        private Map<Expr, Object> many;

        Object get(Expr e) {
            if (many != null) return many.containsKey(e) ? many.get(e) : NONE;
            for (int i = 0; i < size; i++) {
                if (keys[i] == e) return values[i];
            }
            return NONE;
        }

        void put(Expr e, Object v) {
            if (many != null) {
                many.put(e, v);
            } else if (size == SMALL) {
                many = new IdentityHashMap<>();
                for (int i = 0; i < size; i++) many.put(keys[i], values[i]);
                many.put(e, v);
                keys = null;
                values = null;
            } else {
                if (keys == null) {
                    keys = new Expr[SMALL];
                    values = new Object[SMALL];
                }
                keys[size] = e;
                values[size++] = v;
            }
        }
    }
}
