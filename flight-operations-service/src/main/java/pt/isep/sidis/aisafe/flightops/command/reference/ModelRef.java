package pt.isep.sidis.aisafe.flightops.command.reference;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Cópia local de um modelo do Aircraft ({@code aircraft.model.*}): o alcance conta para US212. */
@Entity
@Table(name = "fo_model_ref")
public class ModelRef {

    @Id
    @Column(length = 60)
    private String modelName;
    @Column(length = 40)
    private String manufacturer;
    private Double maximumRange;
    private long sourceVersion;

    protected ModelRef() {}

    public ModelRef(String modelName, String manufacturer, Double maximumRange, long sourceVersion) {
        this.modelName = modelName;
        this.manufacturer = manufacturer;
        this.maximumRange = maximumRange;
        this.sourceVersion = sourceVersion;
    }

    public void update(String manufacturer, Double maximumRange, long sourceVersion) {
        this.manufacturer = manufacturer;
        this.maximumRange = maximumRange;
        this.sourceVersion = sourceVersion;
    }

    public String getModelName() { return modelName; }
    public String getManufacturer() { return manufacturer; }
    public Double getMaximumRange() { return maximumRange; }
    public long getSourceVersion() { return sourceVersion; }
}
