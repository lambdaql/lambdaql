package org.lambdaql.engine.load;

import org.lambdaql.i18n.LqlMessage;
import org.lambdaql.exception.LambdaAnalysisException;

import java.io.IOException;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.io.Serializable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.SerializedLambda;

/**
 * Gets the {@link SerializedLambda} of a serializable lambda.
 * <p>
 * It does not call the private {@code writeReplace} method with reflection ({@code setAccessible}).
 * For a lambda class it gets a handle to {@code writeReplace} with {@link MethodHandles#privateLookupIn}, once per
 * class, and calls it. This is the same method Java serialization calls. The lookup works when the lambda's package is
 * open to this library: always on the class path, and in a named module that opens the package.
 * <p>
 * When the lookup is not allowed, and for a serializable class that is not a lambda class, it starts normal Java
 * serialization: {@link ObjectOutputStream} calls {@code writeReplace} itself
 * and passes the result to {@link ObjectOutputStream#replaceObject}. We catch the {@code SerializedLambda}
 * there and write null in its place, so the stream ends without reading the captured values. Because of that, the
 * captured values do not need to be serializable.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/engine/load/LoadExamplesTest.java">LoadExamplesTest</a>):
 * {@snippet class="org.lambdaql.engine.load.LoadExamplesTest" region="extract"}
 */
public final class SerializedLambdaExtractor {

    private SerializedLambdaExtractor() {
    }

    /**
     * Gets the lambda information.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/engine/load/LoadExamplesTest.java">LoadExamplesTest</a>):
     * {@snippet class="org.lambdaql.engine.load.LoadExamplesTest" region="extract"}
     * {@snippet class="org.lambdaql.engine.load.LoadExamplesTest" region="not-serializable"}
     *
     * @param lambda a lambda whose functional interface extends {@link Serializable}
     * @return the body location and captured values
     * @throws LambdaAnalysisException if {@code lambda} is null, not serializable, or not a lambda
     *                                 (for example an anonymous class)
     */
    public static LambdaRef extract(Object lambda) {
        if (lambda == null) {
            throw LqlMessage.LAMBDA_NULL.exception();
        }
        if (!(lambda instanceof Serializable)) {
            throw LqlMessage.LAMBDA_NOT_SERIALIZABLE.exception(lambda.getClass().getName());
        }
        if (lambda.getClass().isHidden()) {
            MethodHandle writeReplace = WRITE_REPLACE.get(lambda.getClass());
            if (writeReplace != NO_HANDLE) {
                Object replaced;
                try {
                    replaced = (Object) writeReplace.invokeExact(lambda);
                } catch (Error e) {
                    throw e;
                } catch (Throwable e) {
                    replaced = null;                // unexpected: the stream below reports the real problem
                }
                if (replaced instanceof SerializedLambda sl) return new LambdaRef(lambda.getClass(), sl);
            }
        }
        Capture out = CAPTURE.get();
        // A lambda class is hidden, and the lambda is the first object written, so its SerializedLambda comes first and
        // the stream can simply write null in its place and end. Throwing Found to stop was about 3% of a byId query's
        // time (profile, 2027-01-01). Other serializable classes keep Found: returning null would go on writing their
        // other fields, which may not be serializable.
        boolean hidden = lambda.getClass().isHidden();
        try {
            out.reset();
            out.found = null;
            out.stopWithNull = hidden;
            out.writeObject(lambda);
            if (hidden && out.found != null) return new LambdaRef(lambda.getClass(), out.found);
        } catch (Found found) {
            return new LambdaRef(lambda.getClass(), found.lambda);
        } catch (IOException e) {
            CAPTURE.remove();                       // the stream may be in a bad state: the next call makes a new one
            throw LqlMessage.SERIALIZED_LAMBDA_FAILED.exceptionCausedBy(null, e, lambda.getClass().getName());
        } finally {
            out.found = null;
            if (hidden) {
                try {
                    out.reset();                    // the stream remembers the lambda it replaced: let go of it
                } catch (IOException e) {
                    CAPTURE.remove();
                }
            }
        }
        throw LqlMessage.NOT_A_LAMBDA.exception(lambda.getClass().getName());
    }

    /** Stands for "no handle" in {@link #WRITE_REPLACE}. */
    private static final MethodHandle NO_HANDLE = MethodHandles.dropArguments(
            MethodHandles.constant(Object.class, null), 0, Object.class);

    /**
     * The {@code writeReplace} handle of each lambda class, or {@link #NO_HANDLE} when the lookup is not allowed.
     * Writing the lambda to an {@link ObjectOutputStream} to get it was about 0.1 to 0.2 µs per lambda (profile,
     * 2027-01-01); calling the handle takes about 20 to 30 ns. A {@link ClassValue} entry goes away with its lambda
     * class, and reading it takes no lock.
     */
    private static final ClassValue<MethodHandle> WRITE_REPLACE = new ClassValue<>() {
        @Override
        protected MethodHandle computeValue(Class<?> type) {
            try {
                MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(type, MethodHandles.lookup());
                // (Object)Object, so each call is an exact call with no type adaptation
                return lookup.findVirtual(type, "writeReplace", MethodType.methodType(Object.class))
                        .asType(MethodType.methodType(Object.class, Object.class));
            } catch (ReflectiveOperationException | RuntimeException e) {
                return NO_HANDLE;           // a named module that does not open the package: use the stream
            }
        }
    };

    /**
     * One capture stream per thread. Making an {@link ObjectOutputStream} for every call was a visible part of a
     * query's time (benchmark, 2026-11-23). Reusing it is safe: the stream writes to nothing, {@code writeObject}
     * restores its depth and mode even when {@link Found} stops it (it is thrown before the lambda gets a handle),
     * and {@link ObjectOutputStream#reset()} clears it before each use. When null is written in place of a lambda, the
     * stream remembers the lambda, so it is reset again after that use and keeps no captured value.
     */
    private static final ThreadLocal<Capture> CAPTURE = ThreadLocal.withInitial(() -> {
        try {
            return new Capture();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    });

    /** Thrown inside {@link Capture} to stop serialization as soon as the lambda is found. */
    private static final class Found extends RuntimeException {
        /** The found lambda. */
        final transient SerializedLambda lambda;

        /**
         * @param lambda the found lambda
         */
        Found(SerializedLambda lambda) {
            super(null, null, false, false);
            this.lambda = lambda;
        }
    }

    /** An output stream that writes nothing and stops at the first {@link SerializedLambda}. */
    private static final class Capture extends ObjectOutputStream {
        /** The lambda found when {@link #stopWithNull} is set, or null. */
        SerializedLambda found;

        /** Write null in place of the first lambda and keep it in {@link #found}, instead of throwing {@link Found}. */
        boolean stopWithNull;

        /**
         * @throws IOException never in practice (the target is a null stream)
         */
        Capture() throws IOException {
            super(OutputStream.nullOutputStream());
            enableReplaceObject(true);
        }

        /**
         * Called by Java serialization after {@code writeReplace}.
         *
         * @param obj the object to write
         * @return {@code obj} when it is not a lambda; null in place of the lambda when {@link #stopWithNull} is set
         * @throws Found when {@code obj} is a {@link SerializedLambda} and {@link #stopWithNull} is not set
         */
        @Override
        protected Object replaceObject(Object obj) {
            if (obj instanceof SerializedLambda sl) {
                if (!stopWithNull) throw new Found(sl);
                if (found == null) found = sl;
                return null;
            }
            return obj;
        }
    }
}
