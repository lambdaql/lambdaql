package org.lambdaql.query;

import jakarta.persistence.*;

import java.util.ArrayList;
import java.util.List;

/**
 * Test entity with an association mapped EAGER (table {@code crates}): the customer who owns the crate
 * ({@code @ManyToOne} without a fetch type is EAGER) and a list of tags ({@code @ElementCollection}, LAZY).
 * {@code FetchQueryTest} uses it to check that an entity graph hint keeps the EAGER customer unloaded while
 * {@code fetch} reads the tags.
 */
@Entity
@Table(name = "crates")
public class Crate {

    @Id
    private Long id;

    private String name;

    /** The owner; EAGER because {@code @ManyToOne} is EAGER unless a fetch type is given. */
    @ManyToOne
    @JoinColumn(name = "customer_id")
    private Customer customer;

    /** The tags (a list of values, table {@code crate_tags}). */
    @ElementCollection
    @CollectionTable(name = "crate_tags", joinColumns = @JoinColumn(name = "crate_id"))
    @Column(name = "tag")
    private List<String> tags = new ArrayList<>();

    /** For JPA. */
    protected Crate() {
    }

    /**
     * Creates a crate.
     *
     * @param id       the id
     * @param name     the name
     * @param customer the owner, or null
     */
    public Crate(Long id, String name, Customer customer) {
        this.id = id;
        this.name = name;
        this.customer = customer;
    }

    /** @return the id */
    public Long getId() {
        return id;
    }

    /** @return the name */
    public String getName() {
        return name;
    }

    /** @return the owner, or null */
    public Customer getCustomer() {
        return customer;
    }

    /** @return the tags */
    public List<String> getTags() {
        return tags;
    }
}
