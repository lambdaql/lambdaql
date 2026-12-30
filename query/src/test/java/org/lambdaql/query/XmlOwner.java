package org.lambdaql.query;

/** Test entity mapped only in {@code lazy-orm.xml} (table {@code xml_owners}), for {@code LazyOrmXmlTest}. */
public class XmlOwner {

    private Long id;

    private String name;

    /** For JPA. */
    protected XmlOwner() {
    }

    /**
     * Creates an owner.
     *
     * @param id   the id
     * @param name the name
     */
    public XmlOwner(Long id, String name) {
        this.id = id;
        this.name = name;
    }

    /** @return the id */
    public Long getId() {
        return id;
    }
}
