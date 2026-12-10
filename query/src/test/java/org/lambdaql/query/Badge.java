package org.lambdaql.query;

import jakarta.persistence.*;

/**
 * Test entity on the owning side of a one-to-one (table {@code badges}): the locker the badge opens
 * ({@code @OneToOne}, EAGER unless a fetch type is given, foreign key {@code locker_id}).
 */
@Entity
@Table(name = "badges")
public class Badge {

    @Id
    private Long id;

    private String code;

    /** The locker this badge opens. */
    @OneToOne
    @JoinColumn(name = "locker_id")
    private Locker locker;

    /** For JPA. */
    protected Badge() {
    }

    /**
     * Creates a badge.
     *
     * @param id     the id
     * @param code   the code
     * @param locker the locker, or null
     */
    public Badge(Long id, String code, Locker locker) {
        this.id = id;
        this.code = code;
        this.locker = locker;
    }

    /** @return the id */
    public Long getId() {
        return id;
    }

    /** @return the code */
    public String getCode() {
        return code;
    }

    /** @return the locker, or null */
    public Locker getLocker() {
        return locker;
    }
}
