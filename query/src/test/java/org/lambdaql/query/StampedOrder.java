package org.lambdaql.query;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** An entity whose {@code @Version} is a time. */
@Entity
@Table(name = "stamped_orders")
@Getter
@Setter
public class StampedOrder {

    @Id
    private Long id;

    private Integer status;

    @Version
    private Instant changedAt;
}
