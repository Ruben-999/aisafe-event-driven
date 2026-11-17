package pt.isep.sidis.aisafe.maintenance.application;

import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftModelInfo;

import java.util.Optional;

/**
 * Port (lado de escrita): o que o Maintenance precisa de saber do Aircraft para validar comandos — se a aeronave e
 * o modelo existem. No A1 eram GETs síncronos; no A2 é uma <b>cópia local</b> alimentada pelos eventos
 * {@code aircraft.aircraft.*} e {@code aircraft.model.*} ({@code command.reference}). Mudar o estado da aeronave já
 * não passa por aqui: é a Saga por eventos.
 */
public interface AircraftGateway {

    Optional<AircraftInfo> findAircraft(String registration);

    Optional<AircraftModelInfo> findAircraftModel(String modelName);
}
