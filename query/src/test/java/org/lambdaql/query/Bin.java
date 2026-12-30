package org.lambdaql.query;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Test entity (table {@code bins}): an element of the EAGER list {@link Zone#getBins()}; its zone is LAZY. */
@Entity
@Table(name = "bins")
public class Bin {

    @Id
    private Long id;

    /** The zone; LAZY, so reading a bin reads no zone. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "zone_id")
    private Zone zone;

    /** For JPA. */
    protected Bin() {
    }

    /**
     * Creates a bin.
     *
     * @param id   the id
     * @param zone the zone
     */
    public Bin(Long id, Zone zone) {
        this.id = id;
        this.zone = zone;
    }

    /** @return the id */
    public Long getId() {
        return id;
    }

    /** @return the zone */
    public Zone getZone() {
        return zone;
    }
}
