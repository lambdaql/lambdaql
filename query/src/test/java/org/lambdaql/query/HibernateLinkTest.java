package org.lambdaql.query;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * lambdaQL is compiled with one Hibernate version and runs with others ({@code testBoot3} runs with Hibernate 6.6). A
 * method with another signature gives {@code NoSuchMethodError} only when the line runs, so this test looks up every
 * Hibernate and JPA method that the compiled classes call.
 */
class HibernateLinkTest {

    @Test
    void everyHibernateMethodExistsAtRunTime() throws Exception {
        Path classes = Path.of(QueryBuilder.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Set<String> calls = new TreeSet<>();
        if (Files.isDirectory(classes)) {
            readAll(classes, calls);
        } else {
            // testClassFile runs with the jar
            try (FileSystem jar = FileSystems.newFileSystem(classes)) {
                readAll(jar.getPath("/"), calls);
            }
        }
        assertTrue(calls.size() > 50, "calls found: " + calls.size());
        List<String> missing = new ArrayList<>();
        for (String call : calls) {
            String[] parts = call.split(" ");
            if (!exists(parts[0], parts[1], parts[2])) missing.add(call);
        }
        assertEquals(List.of(), missing);
    }

    private static void readAll(Path root, Set<String> calls) throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".class") && !p.toString().contains("META-INF")).toList()) {
                read(Files.readAllBytes(f), calls);
            }
        }
    }

    private static void read(byte[] code, Set<String> calls) {
        new ClassReader(code).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String method, String d, boolean itf) {
                        add(owner, method, d);
                    }

                    @Override
                    public void visitInvokeDynamicInsn(String n, String d, Handle bootstrap, Object... args) {
                        for (Object a : args) if (a instanceof Handle h) add(h.getOwner(), h.getName(), h.getDesc());
                    }

                    private void add(String owner, String method, String d) {
                        if (owner.startsWith("org/hibernate/") || owner.startsWith("jakarta/persistence/")) {
                            calls.add(owner + " " + method + " " + d);
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }

    private static boolean exists(String owner, String name, String desc) {
        Class<?> c;
        try {
            c = Class.forName(owner.replace('/', '.'), false, HibernateLinkTest.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            return false;
        }
        if (name.equals("<init>")) {
            return Stream.of(c.getDeclaredConstructors()).anyMatch(k -> Type.getConstructorDescriptor(k).equals(desc));
        }
        for (Class<?> k = c; k != null; k = k.getSuperclass()) if (has(k.getDeclaredMethods(), name, desc)) return true;
        return has(c.getMethods(), name, desc) || (c.isInterface() && has(Object.class.getMethods(), name, desc));
    }

    private static boolean has(Method[] methods, String name, String desc) {
        return Stream.of(methods).anyMatch(m -> m.getName().equals(name) && Type.getMethodDescriptor(m).equals(desc));
    }
}
