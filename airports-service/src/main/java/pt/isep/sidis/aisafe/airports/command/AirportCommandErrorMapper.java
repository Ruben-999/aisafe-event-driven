package pt.isep.sidis.aisafe.airports.command;

import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.airports.domain.AirportAlreadyExistsException;
import pt.isep.sidis.aisafe.airports.domain.AirportNotFoundException;
import pt.isep.sidis.aisafe.airports.domain.DuplicateFacilityException;
import pt.isep.sidis.aisafe.airports.domain.InvalidStatusTransitionException;
import pt.isep.sidis.aisafe.airports.domain.ModelAlreadyCertifiedException;
import pt.isep.sidis.aisafe.messaging.commands.CommandErrorMapper;

/**
 * Traduz as exceções de domínio do Airports (lançadas na dona) para o código HTTP que o cliente recebe — os mesmos
 * códigos do {@code GlobalExceptionHandler} de quando a escrita era síncrona (A1).
 */
@Component
public class AirportCommandErrorMapper implements CommandErrorMapper {

    private final CommandErrorMapper defaults = CommandErrorMapper.defaults();

    @Override
    public Rejection map(Throwable error) {
        if (error instanceof AirportAlreadyExistsException || error instanceof ModelAlreadyCertifiedException
                || error instanceof DuplicateFacilityException || error instanceof InvalidStatusTransitionException) {
            return new Rejection(409, error.getMessage());
        }
        if (error instanceof AirportNotFoundException) {
            return new Rejection(404, error.getMessage());
        }
        return defaults.map(error);
    }
}
