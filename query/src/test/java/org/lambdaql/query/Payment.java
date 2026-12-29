package org.lambdaql.query;

import jakarta.persistence.*;

/** An entity with an optional association to OrderLine, whose own association to Order is required. */
@Entity
@Table(name = "payments")
public class Payment {
    @Id
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY)
    private OrderLine line;

    protected Payment() {}
    public Payment(Long id, OrderLine line) { this.id = id; this.line = line; }
    public Long getId() { return id; }
    public OrderLine getLine() { return line; }
}
