package pt.isep.sidis.aisafe.routes.command;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.commands.CommandHandler;
import pt.isep.sidis.aisafe.messaging.commands.CommandMessage;
import pt.isep.sidis.aisafe.routes.application.RouteCommandService;
import pt.isep.sidis.aisafe.routes.application.RouteCommandService.CreateRoute;
import pt.isep.sidis.aisafe.routes.application.RouteCommandService.UpdateRoute;
import pt.isep.sidis.aisafe.routes.application.RouteView;

import java.util.function.Function;

/**
 * Os comandos que esta instância executa quando é a dona do id da rota (fila {@code routes.commands.<n>}). A
 * biblioteca abre a transação (com a inbox e o evento {@code routes.command.completed}); aqui só se liga cada tipo ao
 * caso de uso.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnCommandSide
public class RouteCommandHandlers {

    @Bean
    CommandHandler<CreateRoute> createRouteHandler(RouteCommandService routes) {
        return handler(RouteEvents.CMD_CREATE, CreateRoute.class, cmd -> {
            RouteView v = routes.create(cmd);
            return CommandHandler.CommandResult.created(v.id(), v);
        });
    }

    @Bean
    CommandHandler<UpdateRoute> updateRouteHandler(RouteCommandService routes) {
        return handler(RouteEvents.CMD_UPDATE, UpdateRoute.class, cmd -> {
            RouteView v = routes.update(cmd);
            return CommandHandler.CommandResult.ok(v.id(), v);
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
