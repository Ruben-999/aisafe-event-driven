package pt.isep.sidis.aisafe.routes.command;

import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.messaging.commands.CommandErrorMapper;
import pt.isep.sidis.aisafe.routes.domain.RouteAlreadyExistsException;
import pt.isep.sidis.aisafe.routes.domain.RouteNotFoundException;
import pt.isep.sidis.aisafe.routes.domain.RouteStateConflictException;

/**
 * Traduz as exceções de domínio do Routes (lançadas na dona) para o código HTTP que o cliente recebe — os mesmos
 * códigos do {@code GlobalExceptionHandler} de quando a escrita era síncrona (A1).
 */
@Component
public class RouteCommandErrorMapper implements CommandErrorMapper {

    private final CommandErrorMapper defaults = CommandErrorMapper.defaults();

    @Override
    public Rejection map(Throwable error) {
        if (error instanceof RouteAlreadyExistsException || error instanceof RouteStateConflictException) {
            return new Rejection(409, error.getMessage());
        }
        if (error instanceof RouteNotFoundException) {
            return new Rejection(404, error.getMessage());
        }
        return defaults.map(error);
    }
}
