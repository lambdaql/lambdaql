package org.lambdaql.query;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import java.util.ArrayList;
import java.util.List;

/**
 * Test entity (table {@code zones}) with EAGER associations of its own, one level under {@link Pallet}: a site
 * ({@code @ManyToOne} is EAGER) and a list of bins ({@code @OneToMany} mapped EAGER).
 */
@Entity
@Table(name = "zones")
public class Zone {

    @Id
    private Long id;

    /** The site; EAGER. */
    @ManyToOne
    @JoinColumn(name = "site_id")
    private Site site;

    /** The bins; EAGER. */
    @OneToMany(mappedBy = "zone", fetch = FetchType.EAGER)
    private List<Bin> bins = new ArrayList<>();

    /** For JPA. */
    protected Zone() {
    }

    /**
     * Creates a zone.
     *
     * @param id   the id
     * @param site the site
     */
    public Zone(Long id, Site site) {
        this.id = id;
        this.site = site;
    }

    /** @return the id */
    public Long getId() {
        return id;
    }

    /** @return the site */
    public Site getSite() {
        return site;
    }

    /** @return the bins */
    public List<Bin> getBins() {
        return bins;
    }
}
