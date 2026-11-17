package pt.isep.sidis.aisafe.aircraft.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AircraftModelRepository extends JpaRepository<AircraftModel, String> {

    List<AircraftModel> findAllByOrderByModelNameAsc();
}
