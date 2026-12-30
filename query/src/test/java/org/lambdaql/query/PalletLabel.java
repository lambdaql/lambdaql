package org.lambdaql.query;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

/**
 * Test entity (table {@code pallet_labels}): the inverse side of {@link Pallet#getLabel()}
 * ({@code @OneToOne(mappedBy)}, which Hibernate cannot make lazy) with an EAGER site of its own.
 */
@Entity
@Table(name = "pallet_labels")
public class PalletLabel {

    @Id
    private Long id;

    /** The pallet; the inverse side, EAGER. */
    @OneToOne(mappedBy = "label")
    private Pallet pallet;

    /** The site that printed the label; EAGER. */
    @ManyToOne
    @JoinColumn(name = "site_id")
    private Site site;

    /** For JPA. */
    protected PalletLabel() {
    }

    /**
     * Creates a label.
     *
     * @param id   the id
     * @param site the site
     */
    public PalletLabel(Long id, Site site) {
        this.id = id;
        this.site = site;
    }

    /** @return the id */
    public Long getId() {
        return id;
    }

    /** @return the pallet */
    public Pallet getPallet() {
        return pallet;
    }

    /** @return the site */
    public Site getSite() {
        return site;
    }
}
