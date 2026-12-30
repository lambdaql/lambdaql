package org.lambdaql.query;

/** Test entity mapped only in {@code lazy-orm.xml} (table {@code xml_lamps}): the owning side of {@link XmlDesk#getLamp()}. */
public class XmlLamp {

    private Long id;

    private XmlDesk desk;

    /** For JPA. */
    protected XmlLamp() {
    }

    /**
     * Creates a lamp.
     *
     * @param id   the id
     * @param desk the desk
     */
    public XmlLamp(Long id, XmlDesk desk) {
        this.id = id;
        this.desk = desk;
    }

    /** @return the id */
    public Long getId() {
        return id;
    }
}
