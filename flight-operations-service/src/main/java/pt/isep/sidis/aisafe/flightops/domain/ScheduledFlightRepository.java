package pt.isep.sidis.aisafe.flightops.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Voos do shard desta réplica. */
public interface ScheduledFlightRepository extends JpaRepository<ScheduledFlight, String> {

    List<ScheduledFlight> findByAircraftRegistrationOrderByScheduleDateAscScheduleTimeAsc(String aircraftRegistration);
}
