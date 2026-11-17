package pt.isep.sidis.aisafe.messaging.commands;

import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.api.ChannelAwareMessageListener;
import org.springframework.transaction.support.TransactionTemplate;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;
import pt.isep.sidis.aisafe.messaging.events.HandlingContext;
import pt.isep.sidis.aisafe.messaging.outbox.Inbox;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Consome a fila de comandos de que esta instância é dona e executa-os <b>um de cada vez</b> (concorrência 1 →
 * serialização por agregado). Para cada comando, numa só transação: inbox (um comando entregue duas vezes não é
 * aplicado duas vezes), {@link CommandHandler}, eventos de domínio e {@code <serviço>.command.completed} na outbox.
 * Se o handler recusar, a transação é desfeita e publica-se {@code <serviço>.command.rejected}. No fim responde a
 * quem enviou (se ainda estiver à espera) e confirma a mensagem.
 */
public class CommandDispatcher implements ChannelAwareMessageListener {

    private static final Logger log = LoggerFactory.getLogger(CommandDispatcher.class);
    static final String INBOX_CONSUMER = "commands";

    /** Payload dos eventos {@code <serviço>.command.completed|rejected}. */
    public record CommandOutcomeEvent(String commandId, String commandType, CommandStatus.State state,
                                      Integer httpStatus, String aggregateId, String message) {}

    private final Map<String, CommandHandler<?>> handlers;
    private final ObjectMapper json;
    private final RabbitTemplate rabbit;
    private final TransactionTemplate transactions;
    private final Inbox inbox;
    private final EventPublisher events;
    private final CommandErrorMapper errors;
    private final String service;

    public CommandDispatcher(List<CommandHandler<?>> handlers, ObjectMapper json, RabbitTemplate rabbit,
                             TransactionTemplate transactions, Inbox inbox, EventPublisher events,
                             CommandErrorMapper errors, String service) {
        this.handlers = handlers.stream().collect(Collectors.toMap(CommandHandler::commandType, Function.identity()));
        this.json = json;
        this.rabbit = rabbit;
        this.transactions = transactions;
        this.inbox = inbox;
        this.events = events;
        this.errors = errors;
        this.service = service;
    }

    @Override
    public void onMessage(Message message, Channel channel) throws IOException {
        long tag = message.getMessageProperties().getDeliveryTag();
        CommandMessage command;
        try {
            command = json.readValue(message.getBody(), CommandMessage.class);
        } catch (RuntimeException unreadable) {
            log.error("Unreadable command message dropped: {}", unreadable.toString());
            channel.basicAck(tag, false);
            return;
        }
        HandlingContext.enterCommand(command.commandId());
        MDC.put("requestId", command.correlationId());
        try {
            CommandReply reply = execute(command);
            if (reply == null) {
                channel.basicNack(tag, false, true); // falha transitória: volta à fila
                return;
            }
            reply(message, reply);
            channel.basicAck(tag, false);
        } finally {
            MDC.remove("requestId");
            HandlingContext.exitCommand();
        }
    }

    /** Executa o comando; devolve {@code null} se a falha for transitória (a mensagem deve voltar à fila). */
    CommandReply execute(CommandMessage command) {
        CommandHandler<?> handler = handlers.get(command.commandType());
        if (handler == null) {
            return reject(command, new CommandErrorMapper.Rejection(400, "Unknown command type " + command.commandType()));
        }
        try {
            return transactions.execute(tx -> {
                if (inbox.alreadyProcessed(command.commandId(), INBOX_CONSUMER)) {
                    log.info("Command {} already processed — duplicate delivery ignored", command.commandId());
                    return new CommandReply(command.commandId(), CommandStatus.State.DONE, 200, null, null, "duplicate");
                }
                return inbox.runOnceAndGet(command.commandId(), INBOX_CONSUMER, () -> apply(handler, command));
            });
        } catch (RuntimeException failure) {
            CommandErrorMapper.Rejection rejection = errors.map(failure);
            if (rejection == null) {
                log.warn("Command {} ({}) hit a transient failure, will retry: {}", command.commandId(),
                        command.commandType(), failure.toString());
                pause();
                return null;
            }
            log.info("Command {} ({}) rejected with {}: {}", command.commandId(), command.commandType(),
                    rejection.httpStatus(), rejection.message());
            return reject(command, rejection);
        }
    }

    private <T> CommandReply apply(CommandHandler<T> handler, CommandMessage command) {
        T payload = json.treeToValue(command.payload(), handler.payloadType());
        CommandHandler.CommandResult result = handler.handle(payload, command);
        JsonNode body = result.body() == null ? null : json.valueToTree(result.body());
        events.publish(service + ".command.completed", command.commandId(), 0,
                new CommandOutcomeEvent(command.commandId(), command.commandType(), CommandStatus.State.DONE,
                        result.httpStatus(), result.aggregateId(), null));
        return new CommandReply(command.commandId(), CommandStatus.State.DONE, result.httpStatus(),
                result.aggregateId(), body, null);
    }

    private CommandReply reject(CommandMessage command, CommandErrorMapper.Rejection rejection) {
        transactions.executeWithoutResult(tx -> inbox.runOnceAndGet(command.commandId(), INBOX_CONSUMER, () ->
                events.publish(service + ".command.rejected", command.commandId(), 0,
                        new CommandOutcomeEvent(command.commandId(), command.commandType(), CommandStatus.State.REJECTED,
                                rejection.httpStatus(), null, rejection.message()))));
        return new CommandReply(command.commandId(), CommandStatus.State.REJECTED, rejection.httpStatus(), null, null,
                rejection.message());
    }

    private void reply(Message request, CommandReply reply) {
        MessageProperties props = request.getMessageProperties();
        if (props.getReplyTo() == null) return;
        try {
            Message answer = MessageBuilder.withBody(json.writeValueAsBytes(reply))
                    .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                    .setCorrelationId(props.getCorrelationId())
                    .build();
            rabbit.send("", props.getReplyTo(), answer);
        } catch (RuntimeException e) {
            // Quem enviou já desistiu (timeout → 202): o resultado chega-lhe pelo evento command.completed/rejected.
            log.debug("Reply to {} not delivered: {}", props.getReplyTo(), e.toString());
        }
    }

    private static void pause() {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
