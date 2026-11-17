package pt.isep.sidis.aisafe.maintenance.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.maintenance.domain.*;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.maintenance.infrastructure.remote.OtherComponentsClient;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;

/**
 * Escritas de registos de manutenção. O registo e o estado da aeronave vivem em componentes diferentes (Maintenance e
 * Aircraft), sem transação comum — por isso as duas operações que mexem nos dois são <b>Sagas</b> (sequência de
 * transações locais com <b>compensação</b> se um passo seguinte falhar):
 *
 * <p><b>Saga "abrir manutenção" (US115a)</b> — passo 0: validar aeronave e template (sem efeitos);
 * T1: gravar o registo ONGOING (local); T2: pôr a aeronave UNDER_MAINTENANCE no Aircraft.
 * Se T2 falhar → <b>C1: cancelar o registo</b> (fica CANCELLED com o motivo) e devolver o erro.</p>
 *
 * <p><b>Saga "concluir manutenção" (US119)</b> — executada na réplica dona. T1: concluir o registo (local);
 * T2: se a aeronave não tiver outras manutenções em curso (em nenhum shard), pô-la AVAILABLE no Aircraft.
 * Se T2 falhar → <b>C1: reabrir o registo</b> e devolver o erro.</p>
 *
 * <p>Sem transação à volta das chamadas remotas: cada passo local é commitado antes de ir à rede (nunca se segura
 * uma ligação à BD à espera do Aircraft). Categorizar (US217) também é executado na réplica dona.</p>
 */
@Service
public class RecordCommandService {

    private static final Logger log = LoggerFactory.getLogger(RecordCommandService.class);

    private final MaintenanceRecordRepository records;
    private final MaintenanceTemplateRepository templates;
    private final PeerClient peerClient;
    private final PeerFanOut fanOut;
    private final OtherComponentsClient others;
    private final Clock clock;
    private final String replicaId;
    private final TransactionTemplate transactions;

    public RecordCommandService(MaintenanceRecordRepository records, MaintenanceTemplateRepository templates,
                                PeerClient peerClient, PeerFanOut fanOut, OtherComponentsClient others, Clock clock,
                                ReplicaProperties replica, PlatformTransactionManager transactionManager) {
        this.records = records;
        this.templates = templates;
        this.peerClient = peerClient;
        this.fanOut = fanOut;
        this.others = others;
        this.clock = clock;
        this.replicaId = replica.id();
        this.transactions = new TransactionTemplate(transactionManager);
    }

    public record OpenRecord(String aircraftRegistration, String templateId, String description, LocalDate startDate,
                             Integer expectedDurationMinutes, String component) {}

    // ------------------------------------------------------------------------------------------------------------
    // Saga 1 — abrir manutenção (US115a)
    // ------------------------------------------------------------------------------------------------------------

    public CommandResult open(OpenRecord cmd) {
        // Passo 0: validações sem efeitos (400/422/409/503) — se falharem, não há nada a compensar.
        if (cmd.aircraftRegistration() == null || cmd.aircraftRegistration().isBlank()) {
            throw new IllegalArgumentException("Aircraft registration is required.");
        }
        String registration = cmd.aircraftRegistration().trim().toUpperCase();
        RecordDetails details = new RecordDetails(cmd.description(), cmd.startDate(), cmd.expectedDurationMinutes());
        ComponentCategory component = ComponentCategory.parse(cmd.component());
        MaintenanceTemplate template = templates.findById(cmd.templateId() == null ? "" : cmd.templateId().trim())
                .orElseThrow(() -> new IllegalStateException("Maintenance template '" + cmd.templateId() + "' does not exist."));
        AircraftInfo aircraft = others.findAircraft(registration)
                .orElseThrow(() -> new IllegalStateException("Aircraft " + registration + " does not exist in the Aircraft component."));
        if (!aircraft.canStartMaintenance()) {
            throw new RecordStateException("Aircraft " + registration + " is " + aircraft.status()
                    + ": maintenance can only start when it is AVAILABLE (or already UNDER_MAINTENANCE).");
        }
        MaintenanceRecord record = MaintenanceRecord.open(registration, aircraft.modelName(), template, details,
                component, clock.instant(), replicaId); // 422 se o template não se aplica ao modelo

        // T1 (local): registo em curso.
        MaintenanceRecord saved = records.save(record);
        log.info("Saga[open {}] T1 done: record {} ONGOING on {}", registration, saved.getId(), replicaId);
        if (aircraft.underMaintenance()) {
            return new CommandResult(RecordView.of(saved), "KEPT_UNDER_MAINTENANCE"); // T2 dispensado
        }

        // T2 (remoto): aeronave UNDER_MAINTENANCE no Aircraft.
        try {
            setAircraftStatus(registration, "UNDER_MAINTENANCE", aircraft.version());
            log.info("Saga[open {}] T2 done: aircraft UNDER_MAINTENANCE", registration);
            return new CommandResult(RecordView.of(saved), "SET_UNDER_MAINTENANCE");
        } catch (RuntimeException failure) {
            // C1: compensar T1.
            String reason = "Saga compensated: the aircraft could not be set UNDER_MAINTENANCE (" + failure.getMessage() + ")";
            transactions.executeWithoutResult(tx -> records.findById(saved.getId()).ifPresent(r -> {
                r.cancel(reason);
                records.save(r);
            }));
            log.warn("Saga[open {}] T2 failed ({}); C1 done: record {} CANCELLED", registration, failure.getMessage(), saved.getId());
            throw new SagaCompensatedException(statusOf(failure), "Maintenance was not opened: the Aircraft component "
                    + "could not set " + registration + " UNDER_MAINTENANCE (" + failure.getMessage()
                    + "). The record was cancelled.", saved.getId(), "record CANCELLED");
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Comandos sobre um registo existente — executados na réplica dona (aqui ou reencaminhados)
    // ------------------------------------------------------------------------------------------------------------

    public Aggregated<CommandResult> execute(String id, RecordCommand command) {
        String key = RecordQueryService.validId(id);
        validate(command);
        Optional<CommandResult> local = executeLocally(key, command);
        if (local.isPresent()) {
            return Aggregated.local(local.get(), replicaId);
        }
        var remote = fanOut.askAllOnce("forward " + command.type() + " " + key, p -> {
            try {
                return peerClient.execute(p, key, command).<Object>map(v -> v).orElse(null);
            } catch (RemoteRejectionException rejected) {
                return rejected; // o par é o dono mas recusou, ou a Saga lá foi compensada
            }
        });
        for (Object outcome : remote.responses().values()) {
            if (outcome instanceof RemoteRejectionException rejected) throw rejected;
            CommandResult result = (CommandResult) outcome;
            log.info("{} of record {} forwarded to owner replica {}", command.type(), key, result.record().homeReplica());
            return new Aggregated<>(result, remote.unavailable(), result.record().homeReplica());
        }
        throw new NotFoundException("Maintenance record '" + key + "'", remote.unavailable());
    }

    /** Executa o comando só se o registo estiver neste shard (usado também pela API interna). */
    public Optional<CommandResult> executeLocally(String id, RecordCommand command) {
        validate(command);
        if (!records.existsById(id)) {
            return Optional.empty();
        }
        return Optional.of(switch (command.type()) {
            case CATEGORIZE -> categorizeLocally(id, command);
            case COMPLETE -> completeLocally(id, command);
        });
    }

    private CommandResult categorizeLocally(String id, RecordCommand command) {
        RecordView updated = transactions.execute(tx -> {
            MaintenanceRecord r = records.findById(id).orElseThrow();
            if (command.version() != null) r.requireVersion(command.version());
            r.categorize(ComponentCategory.parse(command.component()));
            return RecordView.of(records.saveAndFlush(r));
        });
        return new CommandResult(updated, null);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Saga 2 — concluir manutenção (US119), na réplica dona
    // ------------------------------------------------------------------------------------------------------------

    private CommandResult completeLocally(String id, RecordCommand command) {
        String registration = records.findById(id).orElseThrow().getAircraftRegistration();
        Double flightHours = currentFlightHours(registration); // null se o Flight Ops não responder

        // T1 (local): concluir.
        RecordView completed = transactions.execute(tx -> {
            MaintenanceRecord r = records.findById(id).orElseThrow();
            r.requireVersion(command.version());
            Integer actual = command.actualDurationMinutes() != null ? command.actualDurationMinutes()
                    : r.getDetails().expectedDurationMinutes();
            r.complete(new CompletionNotes(LocalDate.now(clock.withZone(ZoneOffset.UTC)), command.notes(),
                    command.cost() == null ? 0.0 : command.cost(), actual, flightHours));
            return RecordView.of(records.saveAndFlush(r));
        });
        log.info("Saga[complete {}] T1 done: record {} COMPLETED", registration, id);

        // Decisão do T2: só se liberta a aeronave se não houver outras manutenções em curso em NENHUM shard.
        RecordSearchCriteria ongoing = new RecordSearchCriteria(registration, null, RecordStatus.ONGOING, null, null);
        boolean otherOngoingHere = records.search(ongoing).stream().anyMatch(r -> !r.getId().equals(id));
        var remote = fanOut.askAll("ongoing maintenance of " + registration, p -> peerClient.search(p, ongoing));
        boolean otherOngoingElsewhere = remote.responses().values().stream().anyMatch(list -> !list.isEmpty());
        if (otherOngoingHere || otherOngoingElsewhere) {
            return new CommandResult(completed, "KEPT_UNDER_MAINTENANCE");
        }
        if (!remote.unavailable().isEmpty()) {
            // Não dá para confirmar que não há outra manutenção em curso no shard que não respondeu: não arriscar.
            return new CommandResult(completed, "UNCHANGED_PEERS_UNAVAILABLE");
        }

        // T2 (remoto): aeronave AVAILABLE no Aircraft.
        try {
            AircraftInfo aircraft = others.findAircraft(registration).orElse(null);
            if (aircraft == null || !aircraft.underMaintenance()) {
                return new CommandResult(completed, "UNCHANGED");
            }
            setAircraftStatus(registration, "AVAILABLE", aircraft.version());
            log.info("Saga[complete {}] T2 done: aircraft AVAILABLE", registration);
            return new CommandResult(completed, "SET_AVAILABLE");
        } catch (RuntimeException failure) {
            // C1: compensar T1.
            transactions.executeWithoutResult(tx -> records.findById(id).ifPresent(r -> {
                r.reopen();
                records.save(r);
            }));
            log.warn("Saga[complete {}] T2 failed ({}); C1 done: record {} reopened", registration, failure.getMessage(), id);
            throw new SagaCompensatedException(statusOf(failure), "Maintenance was not completed: the Aircraft component "
                    + "could not set " + registration + " AVAILABLE (" + failure.getMessage()
                    + "). The record was reopened (ONGOING).", id, "record reopened");
        }
    }

    /** Passo remoto das Sagas. Uma nova tentativa se a versão da aeronave mudou entretanto (409). */
    private void setAircraftStatus(String registration, String status, Long version) {
        try {
            others.changeAircraftStatus(registration, status, version);
        } catch (RemoteRejectionException e) {
            if (e.status() != 409) throw e;
            AircraftInfo fresh = others.findAircraft(registration).orElseThrow(() -> e);
            if (status.equalsIgnoreCase(fresh.status())) return; // já está como queremos
            others.changeAircraftStatus(registration, status, fresh.version());
        }
    }

    private Double currentFlightHours(String registration) {
        try {
            return others.flightStatsByAircraft().stream()
                    .filter(s -> registration.equalsIgnoreCase(s.aircraftRegistration()))
                    .mapToDouble(RemoteData.FlightStats::flightHours).findFirst().orElse(0.0);
        } catch (DependencyUnavailableException e) {
            return null;
        }
    }

    private static int statusOf(RuntimeException failure) {
        return failure instanceof RemoteRejectionException rejected ? rejected.status() : 503;
    }

    private static void validate(RecordCommand command) {
        if (command == null || command.type() == null) {
            throw new IllegalArgumentException("Command type is required.");
        }
        switch (command.type()) {
            case CATEGORIZE -> ComponentCategory.parse(command.component());
            case COMPLETE -> {
                if (command.notes() == null || command.notes().isBlank()) {
                    throw new IllegalArgumentException("Completion notes cannot be empty.");
                }
                if (command.version() == null) {
                    throw new IllegalArgumentException("The record version is required (If-Match header).");
                }
                if (command.cost() != null && command.cost() < 0) {
                    throw new IllegalArgumentException("Cost cannot be negative.");
                }
                if (command.actualDurationMinutes() != null && command.actualDurationMinutes() <= 0) {
                    throw new IllegalArgumentException("Actual duration must be greater than zero.");
                }
            }
        }
    }
}
