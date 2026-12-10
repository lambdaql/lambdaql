package org.lambdaql.query;

import jakarta.persistence.*;

/**
 * Test entity on the inverse side of a one-to-one (table {@code lockers}): the badge that opens the locker
 * ({@code @OneToOne(mappedBy)}, EAGER unless a fetch type is given). Hibernate cannot make this side lazy without
 * bytecode enhancement, so {@code LazyOthersTest} uses it to check that {@code lazyOthers()} reads it with a join.
 */
@Entity
@Table(name = "lockers")
public class Locker {

    @Id
    private Long id;

    private String name;

    /** The badge that opens this locker; the badge holds the foreign key. */
    @OneToOne(mappedBy = "locker")
    private Badge badge;

    /** For JPA. */
    protected Locker() {
    }

    /**
     * Creates a locker.
     *
     * @param id   the id
     * @param name the name
     */
    public Locker(Long id, String name) {
        this.id = id;
        this.name = name;
    }

    /** @return the id */
    public Long getId() {
        return id;
    }

    /** @return the name */
    public String getName() {
        return name;
    }

    /** @return the badge, or null */
    public Badge getBadge() {
        return badge;
    }
}
