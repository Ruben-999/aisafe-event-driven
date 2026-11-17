package pt.isep.sidis.aisafe.airports.application;

import pt.isep.sidis.aisafe.airports.domain.Airport;
import pt.isep.sidis.aisafe.airports.domain.AirportDetails;

import java.time.Instant;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.List;

/**
 * Representação completa de um aeroporto, trocada entre réplicas (API interna) e usada nas respostas.
 * Leva {@code homeReplica} (dona do registo) para se ver onde o dado está guardado.
 */
public record AirportView(String iataCode, String name, String city, String country, String region, String timezone,
                          Double latitude, Double longitude, String status, List<RunwayView> runways,
                          List<ModelRef> certifiedModels, List<FacilityView> facilities, List<PhotoView> photos,
                          HoursView operatingHours, List<ContactView> contacts, Long version, String homeReplica,
                          Instant createdAt) {

    public record RunwayView(String name, Double length, String orientation) {}
    public record ModelRef(String manufacturer, String modelName) {}
    public record FacilityView(String type, String identifier, String description) {}
    public record PhotoView(String url, String caption) {}
    public record HoursView(boolean operates24Hours, LocalTime opens, LocalTime closes) {}
    public record ContactView(String type, String value, String description) {}

    public static AirportView of(Airport a) {
        AirportDetails d = a.getDetails();
        return new AirportView(a.getIataCode().value(), d.name(), d.city(), d.country(), d.region(), d.timezone(),
                d.latitude(), d.longitude(), a.getStatus().name(),
                a.getRunways().stream().map(r -> new RunwayView(r.name(), r.length(), r.orientation())).toList(),
                a.getCertifiedModels().stream().map(m -> new ModelRef(m.manufacturer(), m.modelName()))
                        .sorted(Comparator.comparing(ModelRef::modelName)).toList(),
                a.getFacilities().stream().map(f -> new FacilityView(f.type(), f.identifier(), f.description())).toList(),
                a.getPhotos().stream().map(p -> new PhotoView(p.url(), p.caption())).toList(),
                a.getOperatingHours() == null ? null : new HoursView(a.getOperatingHours().operates24Hours(),
                        a.getOperatingHours().opens(), a.getOperatingHours().closes()),
                a.getContacts().stream().map(c -> new ContactView(c.type(), c.value(), c.description())).toList(),
                a.getVersion(), a.getHomeReplica(), a.getCreatedAt());
    }

    /** Em caso de código IATA duplicado em dois shards, ganha o mais antigo (regra determinística). */
    public boolean createdBefore(AirportView other) {
        int cmp = createdAt.compareTo(other.createdAt);
        return cmp < 0 || (cmp == 0 && homeReplica.compareTo(other.homeReplica) < 0);
    }
}
