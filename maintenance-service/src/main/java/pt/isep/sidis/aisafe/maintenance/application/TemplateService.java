package pt.isep.sidis.aisafe.maintenance.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.maintenance.domain.*;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.maintenance.infrastructure.remote.OtherComponentsClient;

import java.time.Clock;
import java.util.List;

/**
 * US115 — templates de manutenção. Os modelos de aeronave indicados são validados no componente Aircraft (o monólito
 * consultava a tabela de modelos diretamente). Depois de gravado, o template é propagado às réplicas pares.
 */
@Service
public class TemplateService {

    private final MaintenanceTemplateRepository repository;
    private final TemplateReplicationService replication;
    private final OtherComponentsClient others;
    private final Clock clock;
    private final String replicaId;

    public TemplateService(MaintenanceTemplateRepository repository, TemplateReplicationService replication,
                           OtherComponentsClient others, Clock clock, ReplicaProperties replica) {
        this.repository = repository;
        this.replication = replication;
        this.others = others;
        this.clock = clock;
        this.replicaId = replica.id();
    }

    public record CreateTemplate(String name, String type, Integer flightHours, Integer calendarDays,
                                 List<String> checklist, List<String> applicableModels) {}

    public TemplateState create(CreateTemplate cmd) {
        // 1. Validação local (400) antes de ir à rede.
        MaintenanceTemplate template = MaintenanceTemplate.create(cmd.name(), TemplateType.parse(cmd.type()),
                new MaintenanceInterval(cmd.flightHours(), cmd.calendarDays()), cmd.checklist(), cmd.applicableModels(),
                clock.instant(), replicaId);
        if (repository.existsById(template.getId())) {
            throw new TemplateAlreadyExistsException(template.getName());
        }
        // 2. Cada modelo tem de existir no Aircraft (422); Aircraft todo em baixo → 503.
        for (String model : template.getApplicableModels()) {
            if (others.findAircraftModel(model).isEmpty()) {
                throw new IllegalStateException("Aircraft model '" + model + "' does not exist in the Aircraft component.");
            }
        }
        // 3. Grava e replica.
        TemplateState saved = TemplateState.of(repository.save(template));
        replication.propagate(saved);
        return saved;
    }

    @Transactional(readOnly = true)
    public List<TemplateState> list() {
        return repository.findAllByOrderByNameAsc().stream().map(TemplateState::of).toList();
    }

    /** Os templates estão em todas as réplicas: a leitura é sempre local. */
    @Transactional(readOnly = true)
    public TemplateState get(String id) {
        return repository.findById(id).map(TemplateState::of)
                .orElseThrow(() -> new NotFoundException("Maintenance template '" + id + "'", List.of()));
    }
}
