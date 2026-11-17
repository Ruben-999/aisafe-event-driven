package pt.isep.sidis.aisafe.aircraft.api;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pt.isep.sidis.aisafe.aircraft.application.AircraftCommandService;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelState;
import pt.isep.sidis.aisafe.aircraft.application.AircraftQueryService;
import pt.isep.sidis.aisafe.aircraft.application.AircraftView;
import pt.isep.sidis.aisafe.aircraft.application.ModelReplicationService;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModelRepository;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftSearchCriteria;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftStatus;
import pt.isep.sidis.aisafe.aircraft.domain.RegistrationNumber;

import java.util.List;
import java.util.Map;

/**
 * API interna, usada só entre réplicas do Aircraft (papel SERVICE: mTLS ou chave de serviço).
 * Responde <b>apenas com os dados deste shard</b> — nunca reencaminha — por isso não há ciclos r1 → r2 → r1.
 * Não aparece no Swagger público.
 */
@Hidden
@RestController
@RequestMapping("/internal")
public class InternalPeerController {

    private final AircraftQueryService queries;
    private final AircraftCommandService commands;
    private final ModelReplicationService replication;
    private final AircraftModelRepository models;

    public InternalPeerController(AircraftQueryService queries, AircraftCommandService commands,
                                  ModelReplicationService replication, AircraftModelRepository models) {
        this.queries = queries;
        this.commands = commands;
        this.replication = replication;
        this.models = models;
    }

    // --- Aeronaves (shard local) ---

    @GetMapping("/aircrafts/{registrationNumber}")
    public ResponseEntity<AircraftView> localAircraft(@PathVariable String registrationNumber) {
        return ResponseEntity.of(queries.findLocal(new RegistrationNumber(registrationNumber)));
    }

    @GetMapping("/aircrafts")
    public List<AircraftView> localSearch(@RequestParam(required = false) String model,
                                          @RequestParam(required = false) String status,
                                          @RequestParam(required = false) Integer year) {
        return queries.searchLocal(AircraftSearchCriteria.of(model, status, year));
    }

    /** Alteração de estado reencaminhada por um par: aplica-se só se a aeronave estiver neste shard. */
    @PatchMapping("/aircrafts/{registrationNumber}/status")
    public ResponseEntity<AircraftView> localStatusChange(@PathVariable String registrationNumber,
                                                          @RequestBody Map<String, Object> body) {
        Object version = body.get("version");
        return ResponseEntity.of(commands.changeStatusLocally(new RegistrationNumber(registrationNumber),
                AircraftStatus.parse(String.valueOf(body.get("status"))),
                version == null ? null : Long.valueOf(version.toString())));
    }

    // --- Modelos (replicação total) ---

    @GetMapping("/aircraft-models")
    public List<AircraftModelState> allModels() {
        return replication.snapshot();
    }

    @GetMapping("/aircraft-models/{modelName}")
    public ResponseEntity<AircraftModelState> model(@PathVariable String modelName) {
        return ResponseEntity.of(models.findById(modelName).map(AircraftModelState::of));
    }

    /** Recebe o estado de um modelo vindo de um par e aplica-o (last-writer-wins). */
    @PutMapping("/aircraft-models/{modelName}")
    public Map<String, String> receiveModel(@PathVariable String modelName, @RequestBody AircraftModelState state) {
        if (!modelName.equals(state.modelName())) {
            throw new IllegalArgumentException("Path model name does not match body model name.");
        }
        return Map.of("result", replication.apply(state).name());
    }
}
