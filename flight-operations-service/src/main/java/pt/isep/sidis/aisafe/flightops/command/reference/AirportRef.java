package pt.isep.sidis.aisafe.flightops.command.reference;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Cópia local de um aeroporto do Airports ({@code airports.airport.*}); modelos certificados em "fabricante|modelo;...". */
@Entity
@Table(name = "fo_airport_ref")
public class AirportRef {

    @Id
    @Column(length = 3)
    private String iataCode;
    @Column(length = 30)
    private String status;
    @Column(length = 4000)
    private String certifiedModels;
    private long sourceVersion;

    protected AirportRef() {}

    public AirportRef(String iataCode, String status, String certifiedModels, long sourceVersion) {
        this.iataCode = iataCode;
        this.status = status;
        this.certifiedModels = certifiedModels;
        this.sourceVersion = sourceVersion;
    }

    public void update(String status, String certifiedModels, long sourceVersion) {
        this.status = status;
        this.certifiedModels = certifiedModels;
        this.sourceVersion = sourceVersion;
    }

    public String getIataCode() { return iataCode; }
    public String getStatus() { return status; }
    public String getCertifiedModels() { return certifiedModels; }
    public long getSourceVersion() { return sourceVersion; }
}
