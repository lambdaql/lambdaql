package org.lambdaql.query;

import jakarta.persistence.*;

/** An entity with a converter that throws an Error (for example a missing class) while the statement is bound. */
@Entity
@Table(name = "broken_rows")
public class BrokenRow {
    public static class Broken implements AttributeConverter<String, String> {
        @Override public String convertToDatabaseColumn(String v) {
            if ("boom".equals(v)) throw new NoClassDefFoundError("missing class");
            return v;
        }
        @Override public String convertToEntityAttribute(String v) { return v; }
    }
    @Id private Long id;
    @Convert(converter = Broken.class) private String code;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCode() { return code; }
    public void setCode(String c) { this.code = c; }
}
