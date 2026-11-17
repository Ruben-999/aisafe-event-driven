package pt.isep.sidis.aisafe.aircraft.command;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.aircraft.application.AircraftCommandService;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.MessagingProperties;
import pt.isep.sidis.aisafe.messaging.commands.Partitioner;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import pt.isep.sidis.aisafe.messaging.outbox.Inbox;

import java.util.List;

/**
 * Saga (coreografia), lado do Aircraft (Desenho §6.6). Reage aos eventos do registo de manutenção:
 * <ul>
 *   <li>{@code maintenance.record.requested} → tenta pôr a aeronave em manutenção (started / rejected);</li>
 *   <li>{@code maintenance.record.completed} ou {@code .cancelled} → tira o hold e, sem mais holds, liberta-a.</li>
 * </ul>
 * Todas as instâncias recebem os eventos, mas só a <b>dona da matrícula</b> age; a {@link Inbox} garante um efeito por
 * evento. Não há orquestrador: cada serviço sabe o que fazer quando vê o evento do outro.
 */
@Component
@ConditionalOnCommandSide
public class MaintenanceSagaParticipant implements EventHandler {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceSagaParticipant.class);

    private final AircraftCommandService aircraft;
    private final Inbox inbox;
    private final Partitioner partitioner;
    private final int myIndex;

    public MaintenanceSagaParticipant(AircraftCommandService aircraft, Inbox inbox, Partitioner partitioner,
                                      MessagingProperties messaging) {
        this.aircraft = aircraft;
        this.inbox = inbox;
        this.partitioner = partitioner;
        this.myIndex = messaging.instanceIndex();
    }

    @Override
    public List<String> routingPatterns() {
        return List.of("maintenance.record.requested", "maintenance.record.completed", "maintenance.record.cancelled");
    }

    @Override
    @Transactional
    public void handle(EventEnvelope event) {
        String registration = event.payload().path("aircraftRegistration").asString("").trim().toUpperCase();
        String recordId = event.aggregateId();
        if (registration.isEmpty() || partitioner.ownerOf(registration) != myIndex) {
            return; // a aeronave não é desta instância
        }
        inbox.runOnce(event.eventId(), name(), () -> {
            if (event.eventType().endsWith(".requested")) {
                log.info("Saga[{}] maintenance requested for {}", recordId, registration);
                aircraft.startMaintenance(registration, recordId);
            } else {
                log.info("Saga[{}] maintenance {} for {} → release", recordId,
                        event.eventType().substring(event.eventType().lastIndexOf('.') + 1), registration);
                aircraft.releaseMaintenance(registration, recordId);
            }
        });
    }
}
