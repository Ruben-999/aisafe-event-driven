package pt.isep.sidis.aisafe.airports.application;

import java.time.Instant;
import java.util.List;

/**
 * Payload dos eventos {@code airports.airport.*} (event-carried state transfer, {@code docs/Eventos.md}): o estado
 * completo do aeroporto depois da alteração e o campo {@code change}, que diz o que mudou (só para logs; os
 * consumidores fazem <i>upsert</i> do estado inteiro). Os campos coincidem com os de {@link AirportView}, por isso o
 * lado de leitura lê-o diretamente como {@code AirportView} (ignora {@code change}: <i>tolerant reader</i>).
 */
public record AirportEventPayload(String iataCode, String name, String city, String country, String region,
                                  String timezone, Double latitude, Double longitude, String status,
                                  List<AirportView.RunwayView> runways, List<AirportView.ModelRef> certifiedModels,
                                  List<AirportView.FacilityView> facilities, List<AirportView.PhotoView> photos,
                                  AirportView.HoursView operatingHours, List<AirportView.ContactView> contacts,
                                  Long version, String homeReplica, Instant createdAt, String change) {

    public static AirportEventPayload of(AirportView v, String change) {
        return new AirportEventPayload(v.iataCode(), v.name(), v.city(), v.country(), v.region(), v.timezone(),
                v.latitude(), v.longitude(), v.status(), v.runways(), v.certifiedModels(), v.facilities(), v.photos(),
                v.operatingHours(), v.contacts(), v.version(), v.homeReplica(), v.createdAt(), change);
    }
}
