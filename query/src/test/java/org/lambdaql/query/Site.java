package org.lambdaql.query;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Test entity without associations (table {@code sites}): the end of the EAGER chains that {@code LazyPathTest} reads
 * (ROADMAP D89 stage 2).
 */
@Entity
@Table(name = "sites")
public class Site {

    @Id
    private Long id;

    private String name;

    /** For JPA. */
    protected Site() {
    }

    /**
     * Creates a site.
     *
     * @param id   the id
     * @param name the name
     */
    public Site(Long id, String name) {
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
}
