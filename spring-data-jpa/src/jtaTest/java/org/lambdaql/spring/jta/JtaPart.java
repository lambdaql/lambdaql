package org.lambdaql.spring.jta;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** A test entity: a part of a box, with a LAZY link to its box. */
@Entity
@Table(name = "SQ_JTA_PART")
public class JtaPart {

    @Id
    private Long id;
    private int qty;
    @ManyToOne(fetch = FetchType.LAZY)
    private JtaBox box;

    /** Needed by JPA. */
    protected JtaPart() {
    }

    /**
     * Creates a part.
     *
     * @param id  the id
     * @param qty the quantity
     * @param box the box that holds this part
     */
    public JtaPart(Long id, int qty, JtaBox box) {
        this.id = id;
        this.qty = qty;
        this.box = box;
    }

    /** @return the id */
    public Long getId() {
        return id;
    }

    /** @return the quantity */
    public int getQty() {
        return qty;
    }

    /** @param qty the new quantity */
    public void setQty(int qty) {
        this.qty = qty;
    }

    /** @return the box (LAZY) */
    public JtaBox getBox() {
        return box;
    }
}
