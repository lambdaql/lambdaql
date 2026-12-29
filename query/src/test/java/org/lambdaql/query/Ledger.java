package org.lambdaql.query;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/** An entity with a {@code BigDecimal} column. */
@Entity
@Table(name = "ledgers")
@Getter
@Setter
public class Ledger {

    @Id
    private Long id;

    @Column(precision = 12, scale = 2)
    private BigDecimal amount;

    private Integer cnt;
}
