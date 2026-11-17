package pt.isep.sidis.aisafe.maintenance.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.maintenance.command.MaintenanceEvents;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceInterval;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceTemplate;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceTemplateRepository;
import pt.isep.sidis.aisafe.maintenance.domain.TemplateAlreadyExistsException;
import pt.isep.sidis.aisafe.maintenance.domain.TemplateType;
import pt.isep.sidis.aisafe.maintenance.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;

import java.time.Clock;
import java.util.List;

/**
 * Templates de manutenção (US115), lado de escrita. Executado na instância dona do nome do template; publica
 * {@code maintenance.template.created} e as outras instâncias de escrita aplicam-no ({@link #applyReplica}), porque
 * todas precisam dos templates para abrir registos.
 */
@Service
@ConditionalOnCommandSide
public class TemplateService {

    private final MaintenanceTemplateRepository repository;
    private final AircraftGateway aircraft;
    private final EventPublisher events;
    private final Clock clock;
    private final String instanceId;

    public TemplateService(MaintenanceTemplateRepository repository, AircraftGateway aircraft, EventPublisher events,
                           Clock clock, InstanceProperties instance) {
        this.repository = repository;
        this.aircraft = aircraft;
        this.events = events;
        this.clock = clock;
        this.instanceId = instance.id();
    }

    public record CreateTemplate(String name, String type, Integer flightHours, Integer calendarDays,
                                 List<String> checklist, List<String> applicableModels) {}

    @Transactional
    public TemplateState create(CreateTemplate cmd) {
        MaintenanceTemplate template = MaintenanceTemplate.create(cmd.name(), TemplateType.parse(cmd.type()),
                new MaintenanceInterval(cmd.flightHours(), cmd.calendarDays()), cmd.checklist(), cmd.applicableModels(),
                clock.instant(), instanceId);
        if (repository.existsById(template.getId())) {
            throw new TemplateAlreadyExistsException(template.getName());
        }
        for (String model : template.getApplicableModels()) {
            if (aircraft.findAircraftModel(model).isEmpty()) {
                throw new IllegalStateException("Aircraft model '" + model + "' does not exist.");
            }
        }
        TemplateState saved = TemplateState.of(repository.save(template));
        events.publish(MaintenanceEvents.TEMPLATE_CREATED, saved.id(), 0, saved);
        return saved;
    }

    /** Aplica um template publicado pela dona (idempotente: só se for mais recente). */
    @Transactional
    public boolean applyReplica(TemplateState state) {
        MaintenanceTemplate incoming = state.toDomain();
        return repository.findById(state.id())
                .map(local -> {
                    if (!local.isOlderThan(state.updatedAt(), state.originReplica())) return false;
                    local.overwriteWith(incoming);
                    repository.save(local);
                    return true;
                })
                .orElseGet(() -> {
                    repository.save(incoming);
                    return true;
                });
    }
}
