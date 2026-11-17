package pt.isep.sidis.aisafe.aircraft.command;

import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftAlreadyExistsException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModelAlreadyExistsException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModelNotFoundException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftNotFoundException;
import pt.isep.sidis.aisafe.aircraft.domain.StaleVersionException;
import pt.isep.sidis.aisafe.messaging.commands.CommandErrorMapper;

/**
 * Traduz as exceções de domínio do Aircraft (lançadas na dona) para o código HTTP que o cliente recebe —
 * os mesmos códigos do {@code GlobalExceptionHandler} quando a escrita era síncrona.
 */
@Component
public class AircraftCommandErrorMapper implements CommandErrorMapper {

    private final CommandErrorMapper defaults = CommandErrorMapper.defaults();

    @Override
    public Rejection map(Throwable error) {
        if (error instanceof AircraftAlreadyExistsException || error instanceof AircraftModelAlreadyExistsException
                || error instanceof StaleVersionException) {
            return new Rejection(409, error.getMessage());
        }
        if (error instanceof AircraftNotFoundException || error instanceof AircraftModelNotFoundException) {
            return new Rejection(404, error.getMessage());
        }
        return defaults.map(error);
    }
}
