package org.lambdaql.query;

import jakarta.persistence.EntityManagerFactory;

/** Asks Hibernate about its function registry. Hibernate is given by the user at run time. Not public API. */
final class HibernateFunctions {

    private HibernateFunctions() {
    }

    /**
     * Checks if Hibernate already knows a function name (a built-in function such as {@code coalesce} or
     * {@code round}, or a dialect function).
     *
     * @param emf the entity manager factory
     * @param key the function name
     * @return {@code true} if the name is in the Hibernate function registry; {@code false} when Hibernate is not used
     */
    static boolean isKnown(EntityManagerFactory emf, String key) {
        try {
            var sf = emf.unwrap(org.hibernate.engine.spi.SessionFactoryImplementor.class);
            return sf.getQueryEngine().getSqmFunctionRegistry().findFunctionDescriptor(key) != null;
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /**
     * Finds the table and column of an entity property (for the Oracle function-based index check, PR8).
     *
     * @param sf     the session factory
     * @param entity the entity class
     * @param path   the property path, for example {@code price}
     * @return {table, column, schema}, or null when it cannot be found; the schema is null when the table name has
     *         none (the table is then looked up in the session's default schema or search path)
     */
    static String[] tableAndColumn(org.hibernate.SessionFactory sf, Class<?> entity, String path) {
        try {
            var persister = sf.unwrap(org.hibernate.engine.spi.SessionFactoryImplementor.class)
                    .getMappingMetamodel().getEntityDescriptor(entity);
            // the mapping API of Hibernate 6 and 7 (getPropertyColumnNames is gone in 7)
            var attribute = persister.findAttributeMapping(path);
            if (!(attribute instanceof org.hibernate.metamodel.mapping.SelectableMapping column)) return null;
            // the table expression may be qualified: [catalog.]schema.table (@Table(schema = ...), default_schema)
            String table = column.getContainingTableExpression();
            int dot = table.lastIndexOf('.');
            String schema = null;
            if (dot > 0) {
                String qualifier = table.substring(0, dot);
                schema = qualifier.substring(qualifier.lastIndexOf('.') + 1);
            }
            return new String[]{table.substring(dot + 1), column.getSelectionExpression(), schema};
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }
}
