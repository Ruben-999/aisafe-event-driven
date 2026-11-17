package pt.isep.sidis.aisafe.flightops.command;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import pt.isep.sidis.aisafe.flightops.application.FlightCommandService;
import pt.isep.sidis.aisafe.flightops.application.FlightCommandService.ChangeStatus;
import pt.isep.sidis.aisafe.flightops.application.FlightCommandService.CreateFlight;
import pt.isep.sidis.aisafe.flightops.application.FlightView;
import pt.isep.sidis.aisafe.flightops.application.UnknownReferenceException;
import pt.isep.sidis.aisafe.flightops.domain.FlightConflictException;
import pt.isep.sidis.aisafe.flightops.domain.NotFoundException;
import pt.isep.sidis.aisafe.flightops.domain.RequirementsNotMetException;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.commands.CommandErrorMapper;
import pt.isep.sidis.aisafe.messaging.commands.CommandHandler;
import pt.isep.sidis.aisafe.messaging.commands.CommandMessage;

/**
 * Lado de escrita do Flight Ops ({@code flightops-cmd}): os comandos que a dona da matrícula executa e a tradução
 * das recusas para os códigos HTTP do A1.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnCommandSide
public class FlightCommandSide {

    @Bean
    CommandHandler<CreateFlight> scheduleFlightHandler(FlightCommandService flights) {
        return new CommandHandler<>() {
            @Override
            public String commandType() { return FlightEvents.CMD_SCHEDULE; }

            @Override
            public Class<CreateFlight> payloadType() { return CreateFlight.class; }

            @Override
            public CommandResult handle(CreateFlight payload, CommandMessage command) {
                FlightView v = flights.create(payload);
                return CommandResult.created(v.id(), v);
            }
        };
    }

    @Bean
    CommandHandler<ChangeStatus> changeFlightStatusHandler(FlightCommandService flights) {
        return new CommandHandler<>() {
            @Override
            public String commandType() { return FlightEvents.CMD_CHANGE_STATUS; }

            @Override
            public Class<ChangeStatus> payloadType() { return ChangeStatus.class; }

            @Override
            public CommandResult handle(ChangeStatus payload, CommandMessage command) {
                FlightView v = flights.changeStatus(payload);
                return CommandResult.ok(v.id(), v);
            }
        };
    }

    @Bean
    CommandErrorMapper flightCommandErrorMapper() {
        CommandErrorMapper defaults = CommandErrorMapper.defaults();
        return error -> {
            if (error instanceof UnknownReferenceException || error instanceof NotFoundException) {
                return new CommandErrorMapper.Rejection(404, error.getMessage());
            }
            if (error instanceof FlightConflictException) return new CommandErrorMapper.Rejection(409, error.getMessage());
            if (error instanceof RequirementsNotMetException) return new CommandErrorMapper.Rejection(422, error.getMessage());
            return defaults.map(error);
        };
    }
}
