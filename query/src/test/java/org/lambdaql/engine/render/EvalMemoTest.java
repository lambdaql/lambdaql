package org.lambdaql.engine.render;

import org.junit.jupiter.api.Test;
import org.lambdaql.engine.ir.Expr;
import org.objectweb.asm.Type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** Checks {@link EvalMemo} below and past the size where it moves from arrays to hash maps. */
class EvalMemoTest {

    private static Expr place(int i) {
        return new Expr.Captured(i, Type.INT_TYPE);
    }

    @Test
    void keepsValuesByIdentity() {
        EvalMemo memo = new EvalMemo();
        Object[] captured = {1};
        Expr e = place(0);
        assertSame(EvalMemo.NONE, memo.get(captured, e));
        memo.put(captured, e, null);                           // a kept null is not NONE
        assertNull(memo.get(captured, e));
        assertSame(EvalMemo.NONE, memo.get(new Object[]{1}, e));   // equal values, another lambda object
        assertSame(EvalMemo.NONE, memo.get(captured, place(0)));   // equal node, another place
    }

    @Test
    void manyLambdaObjectsAndPlaces() {
        EvalMemo memo = new EvalMemo();
        int n = EvalMemo.SMALL * 3;                            // a batch insert: one lambda object per row
        Object[][] rows = new Object[n][];
        Expr[] places = new Expr[n];
        for (int i = 0; i < n; i++) {
            rows[i] = new Object[]{i};
            places[i] = place(i);
        }
        for (int r = 0; r < n; r++) {
            for (int p = 0; p < n; p++) memo.put(rows[r], places[p], r * 1000 + p);
        }
        for (int r = 0; r < n; r++) {
            for (int p = 0; p < n; p++) assertEquals(r * 1000 + p, memo.get(rows[r], places[p]));
        }
    }
}
