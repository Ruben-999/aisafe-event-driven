package pt.isep.sidis.aisafe.maintenance.command;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import pt.isep.sidis.aisafe.maintenance.application.RecordCommandService;
import pt.isep.sidis.aisafe.maintenance.application.RecordCommandService.CategorizeRecord;
import pt.isep.sidis.aisafe.maintenance.application.RecordCommandService.CompleteRecord;
import pt.isep.sidis.aisafe.maintenance.application.RecordCommandService.OpenRecord;
import pt.isep.sidis.aisafe.maintenance.application.RecordView;
import pt.isep.sidis.aisafe.maintenance.application.TemplateService;
import pt.isep.sidis.aisafe.maintenance.application.TemplateService.CreateTemplate;
import pt.isep.sidis.aisafe.maintenance.application.TemplateState;
import pt.isep.sidis.aisafe.maintenance.application.UnknownAircraftException;
import pt.isep.sidis.aisafe.maintenance.command.eventstore.EventStore;
import pt.isep.sidis.aisafe.maintenance.domain.NotFoundException;
import pt.isep.sidis.aisafe.maintenance.domain.RecordStateException;
import pt.isep.sidis.aisafe.maintenance.domain.TemplateAlreadyExistsException;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.commands.CommandErrorMapper;
import pt.isep.sidis.aisafe.messaging.commands.CommandHandler;
import pt.isep.sidis.aisafe.messaging.commands.CommandMessage;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.function.Function;

/**
 * Lado de escrita do Maintenance: event store, comandos executados na dona, tradução de erros e replicação dos
 * templates entre as instâncias de escrita.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnCommandSide
public class MaintenanceCommandSide {

    @Bean
    EventStore maintenanceEventStore(JdbcTemplate jdbc, ObjectMapper json) {
        return new EventStore(jdbc, json);
    }

    @Bean
    CommandHandler<OpenRecord> openRecordHandler(RecordCommandService records) {
        return handler(MaintenanceEvents.CMD_OPEN, OpenRecord.class, cmd -> {
            RecordView v = records.open(cmd);
            return CommandHandler.CommandResult.created(v.id(), v);
        });
    }

    @Bean
    CommandHandler<CompleteRecord> completeRecordHandler(RecordCommandService records) {
        return handler(MaintenanceEvents.CMD_COMPLETE, CompleteRecord.class, cmd -> {
            RecordView v = records.complete(cmd);
            return CommandHandler.CommandResult.ok(v.id(), v);
        });
    }

    @Bean
    CommandHandler<CategorizeRecord> categorizeRecordHandler(RecordCommandService records) {
        return handler(MaintenanceEvents.CMD_CATEGORIZE, CategorizeRecord.class, cmd -> {
            RecordView v = records.categorize(cmd);
            return CommandHandler.CommandResult.ok(v.id(), v);
        });
    }

    @Bean
    CommandHandler<CreateTemplate> createTemplateHandler(TemplateService templates) {
        return handler(MaintenanceEvents.CMD_CREATE_TEMPLATE, CreateTemplate.class, cmd -> {
            TemplateState t = templates.create(cmd);
            return CommandHandler.CommandResult.created(t.id(), t);
        });
    }

    /** Códigos HTTP das recusas — os mesmos do {@code GlobalExceptionHandler} do A1. */
    @Bean
    CommandErrorMapper maintenanceCommandErrorMapper() {
        CommandErrorMapper defaults = CommandErrorMapper.defaults();
        return error -> {
            if (error instanceof NotFoundException) return new CommandErrorMapper.Rejection(404, error.getMessage());
            if (error instanceof UnknownAircraftException) return new CommandErrorMapper.Rejection(422, error.getMessage());
            if (error instanceof RecordStateException || error instanceof TemplateAlreadyExistsException) {
                return new CommandErrorMapper.Rejection(409, error.getMessage());
            }
            return defaults.map(error);
        };
    }

    /** Os templates são precisos em todas as instâncias de escrita: aplica os publicados pela dona. */
    @Bean
    EventHandler templateReplicaProjector(TemplateService templates, ObjectMapper json) {
        return new EventHandler() {
            @Override
            public List<String> routingPatterns() {
                return List.of("maintenance.template.*");
            }

            @Override
            public String name() {
                return "TemplateReplicaProjector";
            }

            @Override
            public void handle(EventEnvelope event) {
                templates.applyReplica(json.treeToValue(event.payload(), TemplateState.class));
            }
        };
    }

    private static <T> CommandHandler<T> handler(String type, Class<T> payloadType,
                                                 Function<T, CommandHandler.CommandResult> action) {
        return new CommandHandler<>() {
            @Override
            public String commandType() {
                return type;
            }

            @Override
            public Class<T> payloadType() {
                return payloadType;
            }

            @Override
            public CommandResult handle(T payload, CommandMessage command) {
                return action.apply(payload);
            }
        };
    }
}
