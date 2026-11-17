package pt.isep.sidis.aisafe.maintenance.application;

import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftModelInfo;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.FlightStats;

import java.util.List;
import java.util.Optional;

/**
 * Port: o que o Maintenance precisa do Aircraft e do Flight Ops. No A1 eram chamadas REST síncronas (incluindo o
 * passo remoto das Sagas). No A2:
 * <ul>
 *   <li>leituras → cópias locais alimentadas pelos eventos {@code aircraft.*} e {@code flightops.flight.*};</li>
 *   <li>{@link #changeAircraftStatus} → deixa de existir: a Saga passa a coreografia por eventos
 *       ({@code maintenance.record.requested} → {@code aircraft.aircraft.maintenance-started|rejected}).</li>
 * </ul>
 */
public interface AircraftGateway {

    Optional<AircraftInfo> findAircraft(String registration);

    Optional<AircraftModelInfo> findAircraftModel(String modelName);

    AircraftInfo changeAircraftStatus(String registration, String status, Long version);

    List<AircraftInfo> fleet();

    List<FlightStats> flightStatsByAircraft();
}
