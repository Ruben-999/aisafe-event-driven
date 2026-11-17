package pt.isep.sidis.aisafe.messaging.commands;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import pt.isep.sidis.aisafe.messaging.MessagingNames;
import pt.isep.sidis.aisafe.messaging.MessagingProperties;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * Envia um comando para a instância dona do agregado e espera pela resposta até {@code aisafe.messaging.command-timeout}
 * (padrão request-reply do RabbitMQ com <i>direct reply-to</i>, tutorial 6 do Lab 7). Desenho §5.3.
 *
 * <p>O comando passa <b>sempre</b> pela fila da dona, mesmo quando a dona é esta instância: há um único ponto de
 * serialização por agregado e os comandos em espera não são ultrapassados.</p>
 */
public class CommandGateway {

    private static final Logger log = LoggerFactory.getLogger(CommandGateway.class);

    private final RabbitTemplate rabbit;
    private final ObjectMapper json;
    private final Partitioner partitioner;
    private final CommandStatusStore statuses;
    private final MessagingProperties props;
    private final Clock clock;

    /** @param rabbit template dedicado, com {@code replyTimeout} = prazo dos comandos */
    public CommandGateway(RabbitTemplate rabbit, ObjectMapper json, Partitioner partitioner,
                          CommandStatusStore statuses, MessagingProperties props, Clock clock) {
        this.rabbit = rabbit;
        this.json = json;
        this.partitioner = partitioner;
        this.statuses = statuses;
        this.props = props;
        this.clock = clock;
    }

    /**
     * @param commandType  ex. {@code aircraft.register}
     * @param partitionKey chave do agregado (normalizada), escolhe a dona
     * @param payload      dados do comando
     * @throws MessagingUnavailableException se o broker não aceitar o comando
     */
    public CommandOutcome send(String commandType, String partitionKey, Object payload) {
        String commandId = UUID.randomUUID().toString();
        int owner = partitioner.ownerOf(partitionKey);
        String requestId = MDC.get("requestId");
        Instant now = clock.instant();
        CommandMessage command = new CommandMessage(commandId, commandType, props.service(), partitionKey,
                props.instanceId(), now, requestId != null ? requestId : commandId, json.valueToTree(payload));
        Message message = MessageBuilder.withBody(json.writeValueAsBytes(command))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setMessageId(commandId)
                .setType(commandType)
                .setHeader(MessagingNames.HEADER_COMMAND_TYPE, commandType)
                .build();

        statuses.put(CommandStatus.pending(commandId, commandType, now));
        Message reply;
        try {
            reply = rabbit.sendAndReceive(MessagingNames.COMMANDS_EXCHANGE,
                    MessagingNames.commandRoutingKey(props.service(), owner), message);
        } catch (AmqpException e) {
            throw new MessagingUnavailableException("The message broker is unavailable: " + e.getMessage(), e);
        }
        if (reply == null) {
            log.info("Command {} ({}) for owner {} not answered in {} → 202, stays queued", commandId, commandType,
                    owner, props.commandTimeout());
            return new CommandOutcome.Pending(commandId);
        }
        CommandReply answer = json.readValue(reply.getBody(), CommandReply.class);
        statuses.put(new CommandStatus(commandId, commandType, answer.state(), answer.httpStatus(),
                answer.aggregateId(), answer.message(), clock.instant()));
        return answer.state() == CommandStatus.State.DONE
                ? new CommandOutcome.Done(commandId, answer.httpStatus(), answer.aggregateId(), answer.body())
                : new CommandOutcome.Rejected(commandId, answer.httpStatus(), answer.message());
    }

    /** Dona de uma chave (para mostrar nos logs / cabeçalhos). */
    public int ownerOf(String partitionKey) {
        return partitioner.ownerOf(partitionKey);
    }
}
