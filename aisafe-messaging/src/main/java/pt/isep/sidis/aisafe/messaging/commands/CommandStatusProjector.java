package pt.isep.sidis.aisafe.messaging.commands;

import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * Lado de leitura: guarda o resultado de cada comando do serviço ({@code <serviço>.command.*}) no
 * {@link CommandStatusStore} desta instância, para que {@code GET /api/v1/commands/{id}} funcione em qualquer
 * instância e não só na que recebeu o pedido.
 */
public class CommandStatusProjector implements EventHandler {

    private final String service;
    private final CommandStatusStore store;
    private final ObjectMapper json;

    public CommandStatusProjector(String service, CommandStatusStore store, ObjectMapper json) {
        this.service = service;
        this.store = store;
        this.json = json;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of(service + ".command.*");
    }

    @Override
    public void handle(EventEnvelope event) {
        var outcome = json.treeToValue(event.payload(), CommandDispatcher.CommandOutcomeEvent.class);
        store.put(new CommandStatus(outcome.commandId(), outcome.commandType(), outcome.state(), outcome.httpStatus(),
                outcome.aggregateId(), outcome.message(), event.occurredAt()));
    }
}
