package pt.isep.sidis.aisafe.airports.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.util.Locale;
import java.util.Objects;

/**
 * Value Object — modelo de aeronave certificado para operar no aeroporto (US106a). Guarda só a identidade do
 * modelo (fabricante + nome): o modelo pertence ao componente Aircraft e é validado pela API dele ao certificar.
 */
@Embeddable
public class ModelCertification {

    @Column(name = "model_manufacturer")
    private String manufacturer;
    @Column(name = "model_name")
    private String modelName;

    protected ModelCertification() {} // JPA

    public ModelCertification(String manufacturer, String modelName) {
        if (manufacturer == null || manufacturer.isBlank()) throw new IllegalArgumentException("Manufacturer is required.");
        if (modelName == null || modelName.isBlank()) throw new IllegalArgumentException("Model name is required.");
        this.manufacturer = manufacturer.trim();
        this.modelName = modelName.trim();
    }

    public String manufacturer() { return manufacturer; }
    public String modelName() { return modelName; }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof ModelCertification that
                && manufacturer.equalsIgnoreCase(that.manufacturer) && modelName.equalsIgnoreCase(that.modelName));
    }

    @Override
    public int hashCode() {
        return Objects.hash(manufacturer.toLowerCase(Locale.ROOT), modelName.toLowerCase(Locale.ROOT));
    }
}
