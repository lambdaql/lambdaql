package org.lambdaql.spring.jta;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import java.util.ArrayList;
import java.util.List;

/** A test entity: a box with its parts (a collection to fetch). */
@Entity
@Table(name = "SQ_JTA_BOX")
public class JtaBox {

    @Id
    private Long id;
    private String name;
    @OneToMany(mappedBy = "box")
    private List<JtaPart> parts = new ArrayList<>();

    /** Needed by JPA. */
    protected JtaBox() {
    }

    /**
     * Creates a box.
     *
     * @param id   the id
     * @param name the name
     */
    public JtaBox(Long id, String name) {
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

    /** @return the parts of this box */
    public List<JtaPart> getParts() {
        return parts;
    }
}
