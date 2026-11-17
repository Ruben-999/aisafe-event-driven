package pt.isep.sidis.aisafe.aircraft.command;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import pt.isep.sidis.aisafe.aircraft.application.AircraftCommandService;
import pt.isep.sidis.aisafe.aircraft.application.AircraftCommandService.ChangeStatus;
import pt.isep.sidis.aisafe.aircraft.application.AircraftCommandService.RegisterAircraft;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelService;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelService.RegisterModel;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelService.UpdateSpecifications;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelState;
import pt.isep.sidis.aisafe.aircraft.application.AircraftView;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.commands.CommandHandler;
import pt.isep.sidis.aisafe.messaging.commands.CommandMessage;

import java.util.function.Function;

/**
 * Os comandos que esta instância executa quando é a dona (fila {@code aircraft.commands.<n>}). A biblioteca abre a
 * transação (com a inbox e o evento {@code aircraft.command.completed}); aqui só se liga cada tipo ao caso de uso.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnCommandSide
public class AircraftCommandHandlers {

    @Bean
    CommandHandler<RegisterAircraft> registerAircraftHandler(AircraftCommandService aircraft) {
        return handler(AircraftEvents.CMD_REGISTER_AIRCRAFT, RegisterAircraft.class, cmd -> {
            AircraftView v = aircraft.register(cmd);
            return CommandHandler.CommandResult.created(v.registrationNumber(), v);
        });
    }

    @Bean
    CommandHandler<ChangeStatus> changeStatusHandler(AircraftCommandService aircraft) {
        return handler(AircraftEvents.CMD_CHANGE_STATUS, ChangeStatus.class, cmd -> {
            AircraftView v = aircraft.changeStatus(cmd);
            return CommandHandler.CommandResult.ok(v.registrationNumber(), v);
        });
    }

    @Bean
    CommandHandler<RegisterModel> registerModelHandler(AircraftModelService models) {
        return handler(AircraftEvents.CMD_REGISTER_MODEL, RegisterModel.class, cmd -> {
            AircraftModelState s = models.register(cmd);
            return CommandHandler.CommandResult.created(s.modelName(), s);
        });
    }

    @Bean
    CommandHandler<UpdateSpecifications> updateSpecificationsHandler(AircraftModelService models) {
        return handler(AircraftEvents.CMD_UPDATE_SPECS, UpdateSpecifications.class, cmd -> {
            AircraftModelState s = models.updateSpecifications(cmd);
            return CommandHandler.CommandResult.ok(s.modelName(), s);
        });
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
