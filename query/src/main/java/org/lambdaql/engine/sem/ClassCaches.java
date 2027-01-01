package org.lambdaql.engine.sem;

/**
 * Tells whether a lambdaQL cache may keep its value on a class with a {@code ClassValue}. Not public API.
 *
 * <p>A value kept with {@code ClassValue} lives as long as the class. When the class comes from a parent class loader
 * (a shared library of an application server) and lambdaQL from the loader of one web application, a lambdaQL object
 * kept on that class would keep the web application's loader after it is deployed again. Such classes are not cached
 * (the value is found again on each call).
 *
 * <p>Example: an entity class in the same jar set as lambdaQL gives {@code true}; an entity class in a server's shared
 * library, with lambdaQL inside the web application, gives {@code false}.
 */
public final class ClassCaches {

    private ClassCaches() {
    }

    /**
     * Checks that lambdaQL's class loader is the loader of {@code type} or one of its parents, so a lambdaQL object
     * kept on {@code type} keeps no loader that {@code type} does not already keep.
     *
     * <p>Example: {@code ClassCaches.mayKeep(Order.class)} is {@code true} when {@code Order} and lambdaQL are in one
     * application.
     *
     * @param type the class to keep a value on
     * @return {@code true} when a lambdaQL value may be kept on {@code type}
     */
    public static boolean mayKeep(Class<?> type) {
        ClassLoader mine = ClassCaches.class.getClassLoader();
        if (mine == null) return true;                      // lambdaQL on the boot loader: no loader to keep
        for (ClassLoader l = type.getClassLoader(); l != null; l = l.getParent()) {
            if (l == mine) return true;
        }
        return false;
    }
}
