package pt.isep.sidis.aisafe.routes.command.reference;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Cópia local de um aeroporto do Airports ({@code airports.airport.*}), no lado de escrita (PostgreSQL), porque serve
 * para validar a criação de rotas (US110): existe? está OPERATIONAL? coordenadas para a distância.
 *
 * @see AirportReplicaProjector
 */
@Entity
@Table(name = "airport_ref")
public class AirportRef {

    @Id
    @Column(name = "iata_code", length = 3)
    private String iataCode;

    @Column(nullable = false, length = 30)
    private String status;

    private Double latitude;

    private Double longitude;

    /** {@code aggregateVersion} do último evento aplicado (versão do aeroporto na dona do Airports). */
    @Column(name = "source_version", nullable = false)
    private long sourceVersion;

    protected AirportRef() {}

    public AirportRef(String iataCode, String status, Double latitude, Double longitude, long sourceVersion) {
        this.iataCode = iataCode;
        this.status = status;
        this.latitude = latitude;
        this.longitude = longitude;
        this.sourceVersion = sourceVersion;
    }

    /** Aplica um evento mais recente; devolve {@code false} se for repetido ou atrasado. */
    public boolean update(String status, Double latitude, Double longitude, long version) {
        if (version <= sourceVersion) return false;
        this.status = status;
        this.latitude = latitude;
        this.longitude = longitude;
        this.sourceVersion = version;
        return true;
    }

    public String getIataCode() { return iataCode; }
    public String getStatus() { return status; }
    public Double getLatitude() { return latitude; }
    public Double getLongitude() { return longitude; }
    public long getSourceVersion() { return sourceVersion; }
}
