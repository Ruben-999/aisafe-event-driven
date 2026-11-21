package pt.isep.sidis.aisafe.airports.command;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import pt.isep.sidis.aisafe.airports.application.AirportCommandService;
import pt.isep.sidis.aisafe.airports.application.AirportCommandService.ChangeAirport;
import pt.isep.sidis.aisafe.airports.application.AirportCommandService.RegisterAirport;
import pt.isep.sidis.aisafe.airports.application.AirportView;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.commands.CommandHandler;
import pt.isep.sidis.aisafe.messaging.commands.CommandMessage;

import java.util.function.Function;

/**
 * Os comandos que esta instância executa quando é a dona do código IATA (fila {@code airports.commands.<n>}). A
 * biblioteca abre a transação (com a inbox e o evento {@code airports.command.completed}); aqui só se liga cada tipo
 * ao caso de uso.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnCommandSide
public class AirportCommandHandlers {

    @Bean
    CommandHandler<RegisterAirport> registerAirportHandler(AirportCommandService airports) {
        return handler(AirportEvents.CMD_REGISTER, RegisterAirport.class, cmd -> {
            AirportView v = airports.register(cmd);
            return CommandHandler.CommandResult.created(v.iataCode(), v);
        });
    }

    @Bean
    CommandHandler<ChangeAirport> changeAirportHandler(AirportCommandService airports) {
        return handler(AirportEvents.CMD_CHANGE, ChangeAirport.class, cmd -> {
            AirportView v = airports.execute(cmd);
            return CommandHandler.CommandResult.ok(v.iataCode(), v);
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
