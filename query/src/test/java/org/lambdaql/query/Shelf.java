package org.lambdaql.query;

import jakarta.persistence.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Test entity with two collections of values, not of entities (table {@code shelves}): a list of labels
 * ({@code @ElementCollection}) and a map from an item name to a count. {@code FetchQueryTest} uses it to read such
 * collections with {@code fetch} (ROADMAP D87).
 */
@Entity
@Table(name = "shelves")
public class Shelf {

    @Id
    private Long id;

    private String name;

    /** The labels (a list of values, table {@code shelf_labels}). */
    @ElementCollection
    @CollectionTable(name = "shelf_labels", joinColumns = @JoinColumn(name = "shelf_id"))
    @Column(name = "label")
    private List<String> labels = new ArrayList<>();

    /** How many of each item are on the shelf (a map of values, table {@code shelf_stock}). */
    @ElementCollection
    @CollectionTable(name = "shelf_stock", joinColumns = @JoinColumn(name = "shelf_id"))
    @MapKeyColumn(name = "item")
    @Column(name = "qty")
    private Map<String, Integer> stock = new HashMap<>();

    /** For JPA. */
    protected Shelf() {
    }

    /**
     * Creates a shelf.
     *
     * @param id   the id
     * @param name the name
     */
    public Shelf(Long id, String name) {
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

    /** @return the labels */
    public List<String> getLabels() {
        return labels;
    }

    /** @return the count of each item */
    public Map<String, Integer> getStock() {
        return stock;
    }
}
