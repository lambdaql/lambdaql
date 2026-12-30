package org.lambdaql.query;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Test entity (table {@code regions}) with an EAGER parent of the same type (a cycle) and an EAGER site, for the cycle
 * rule of {@code lazy(path)} (ROADMAP D89 stage 2).
 */
@Entity
@Table(name = "regions")
public class Region {

    @Id
    private Long id;

    /** The parent region; EAGER. */
    @ManyToOne
    @JoinColumn(name = "parent_id")
    private Region parent;

    /** The site; EAGER. */
    @ManyToOne
    @JoinColumn(name = "site_id")
    private Site site;

    /** For JPA. */
    protected Region() {
    }

    /**
     * Creates a region.
     *
     * @param id     the id
     * @param parent the parent, or null
     * @param site   the site
     */
    public Region(Long id, Region parent, Site site) {
        this.id = id;
        this.parent = parent;
        this.site = site;
    }

    /** @return the id */
    public Long getId() {
        return id;
    }

    /** @return the parent */
    public Region getParent() {
        return parent;
    }

    /** @return the site */
    public Site getSite() {
        return site;
    }
}
