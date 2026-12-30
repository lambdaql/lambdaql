package org.lambdaql.query;

/**
 * Test entity mapped only in {@code lazy-orm.xml} (table {@code xml_desks}): an EAGER owner and an inverse one-to-one
 * lamp ({@code mapped-by}), which Hibernate cannot make lazy.
 */
public class XmlDesk {

    private Long id;

    private String name;

    private XmlOwner owner;

    private XmlLamp lamp;

    /** For JPA. */
    protected XmlDesk() {
    }

    /**
     * Creates a desk.
     *
     * @param id    the id
     * @param name  the name
     * @param owner the owner
     */
    public XmlDesk(Long id, String name, XmlOwner owner) {
        this.id = id;
        this.name = name;
        this.owner = owner;
    }

    /** @return the id */
    public Long getId() {
        return id;
    }

    /** @return the owner */
    public XmlOwner getOwner() {
        return owner;
    }

    /** @return the lamp */
    public XmlLamp getLamp() {
        return lamp;
    }
}
