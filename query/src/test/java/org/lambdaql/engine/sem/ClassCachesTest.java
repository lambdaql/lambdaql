package org.lambdaql.engine.sem;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which classes a lambdaQL cache may keep values on: classes of lambdaQL's loader or of a loader below it, not classes
 * of a parent or unrelated loader.
 */
class ClassCachesTest {

    /** Defines an empty class {@code gen.Empty} in a new loader with the given parent. */
    private static Class<?> emptyClassIn(ClassLoader parent) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "gen/Empty", null, "java/lang/Object", null);
        cw.visitEnd();
        byte[] bytes = cw.toByteArray();
        var loader = new ClassLoader(parent) {
            Class<?> make() {
                return defineClass("gen.Empty", bytes, 0, bytes.length);
            }
        };
        return loader.make();
    }

    @Test
    void sameLoaderMayKeep() {
        assertTrue(ClassCaches.mayKeep(ClassCachesTest.class));
    }

    @Test
    void childLoaderMayKeep() {
        // a web application below the loader of lambdaQL
        assertTrue(ClassCaches.mayKeep(emptyClassIn(ClassCaches.class.getClassLoader())));
    }

    @Test
    void unrelatedLoaderMayNotKeep() {
        // a loader that does not see lambdaQL's loader, as a shared library above a web application
        assertFalse(ClassCaches.mayKeep(emptyClassIn(ClassLoader.getPlatformClassLoader())));
    }

    @Test
    void bootClassMayNotKeep() {
        assertFalse(ClassCaches.mayKeep(String.class));
    }
}
