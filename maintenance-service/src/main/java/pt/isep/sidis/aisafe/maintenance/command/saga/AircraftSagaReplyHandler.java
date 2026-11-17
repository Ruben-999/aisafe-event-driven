package pt.isep.sidis.aisafe.maintenance.command.saga;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.maintenance.application.RecordCommandService;
import pt.isep.sidis.aisafe.maintenance.command.MaintenanceEvents;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.MessagingProperties;
import pt.isep.sidis.aisafe.messaging.commands.Partitioner;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import pt.isep.sidis.aisafe.messaging.outbox.Inbox;

import java.util.List;

/**
 * Saga (coreografia), lado do Maintenance: reage à resposta do Aircraft ao pedido de manutenção.
 * {@code maintenance-started} → registo ONGOING; {@code maintenance-rejected} → registo CANCELLED (compensação).
 *
 * <p>Todas as instâncias recebem o evento, mas só a <b>dona da matrícula</b> tem o registo e age. A {@link Inbox}
 * garante que um evento entregue duas vezes só tem efeito uma vez.</p>
 */
@Component
@ConditionalOnCommandSide
public class AircraftSagaReplyHandler implements EventHandler {

    private final RecordCommandService records;
    private final Inbox inbox;
    private final Partitioner partitioner;
    private final int myIndex;

    public AircraftSagaReplyHandler(RecordCommandService records, Inbox inbox, Partitioner partitioner,
                                    MessagingProperties messaging) {
        this.records = records;
        this.inbox = inbox;
        this.partitioner = partitioner;
        this.myIndex = messaging.instanceIndex();
    }

    @Override
    public List<String> routingPatterns() {
        return List.of(MaintenanceEvents.AIRCRAFT_MAINTENANCE_STARTED, MaintenanceEvents.AIRCRAFT_MAINTENANCE_REJECTED);
    }

    @Override
    @Transactional
    public void handle(EventEnvelope event) {
        String registration = event.aggregateId();
        String recordId = event.payload().path("maintenanceRecordId").asString(null);
        if (recordId == null || partitioner.ownerOf(registration) != myIndex) {
            return; // não é a dona deste registo
        }
        inbox.runOnce(event.eventId(), name(), () -> {
            if (event.eventType().equals(MaintenanceEvents.AIRCRAFT_MAINTENANCE_STARTED)) {
                records.start(recordId);
            } else {
                records.cancel(recordId, "Rejected by Aircraft: " + event.payload().path("reason").asString("aircraft not available"));
            }
        });
    }
}
