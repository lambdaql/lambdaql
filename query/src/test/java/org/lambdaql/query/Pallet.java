package org.lambdaql.query;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

/**
 * Test entity (table {@code pallets}) with only EAGER associations, for {@code lazy(path)} (ROADMAP D89 stage 2): a
 * zone (which has an EAGER site and an EAGER list of bins), a carrier site and a label (an owning one-to-one whose
 * inverse side is {@link PalletLabel#getPallet()}).
 */
@Entity
@Table(name = "pallets")
public class Pallet {

    @Id
    private Long id;

    /** The zone; EAGER. */
    @ManyToOne
    @JoinColumn(name = "zone_id")
    private Zone zone;

    /** The site that carries the pallet; EAGER. */
    @ManyToOne
    @JoinColumn(name = "carrier_id")
    private Site carrier;

    /** The label; EAGER. */
    @OneToOne
    @JoinColumn(name = "label_id")
    private PalletLabel label;

    /** For JPA. */
    protected Pallet() {
    }

    /**
     * Creates a pallet.
     *
     * @param id      the id
     * @param zone    the zone
     * @param carrier the carrier site
     * @param label   the label
     */
    public Pallet(Long id, Zone zone, Site carrier, PalletLabel label) {
        this.id = id;
        this.zone = zone;
        this.carrier = carrier;
        this.label = label;
    }

    /** @return the id */
    public Long getId() {
        return id;
    }

    /** @return the zone */
    public Zone getZone() {
        return zone;
    }

    /** @return the carrier site */
    public Site getCarrier() {
        return carrier;
    }

    /** @return the label */
    public PalletLabel getLabel() {
        return label;
    }
}
