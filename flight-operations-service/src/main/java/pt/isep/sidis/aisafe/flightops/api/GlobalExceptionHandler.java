package pt.isep.sidis.aisafe.flightops.api;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import pt.isep.sidis.aisafe.flightops.application.DependencyUnavailableException;
import pt.isep.sidis.aisafe.flightops.application.OverlapCheckUnavailableException;
import pt.isep.sidis.aisafe.flightops.application.UnknownReferenceException;
import pt.isep.sidis.aisafe.flightops.domain.FlightConflictException;
import pt.isep.sidis.aisafe.flightops.domain.NotFoundException;
import pt.isep.sidis.aisafe.flightops.domain.RequirementsNotMetException;
import pt.isep.sidis.aisafe.flightops.application.RemoteRejectionException;

import java.util.stream.Collectors;

/** Converte exceções em respostas RFC 9457 (ProblemDetail) com o código HTTP adequado. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(NotFoundException.class)
    public ProblemDetail notFound(NotFoundException e) {
        ProblemDetail problem = problem(HttpStatus.NOT_FOUND, e.getMessage());
        if (!e.unavailableReplicas().isEmpty()) {
            problem.setProperty("partial", true);
            problem.setProperty("unavailableReplicas", e.unavailableReplicas());
        }
        return problem;
    }

    /** Aeronave ou rota inexistente no componente dono (404, como no monólito). */
    @ExceptionHandler(UnknownReferenceException.class)
    public ProblemDetail unknownReference(UnknownReferenceException e) {
        return problem(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(FlightConflictException.class)
    public ProblemDetail conflict(FlightConflictException e) {
        return problem(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(RequirementsNotMetException.class)
    public ProblemDetail requirementsNotMet(RequirementsNotMetException e) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, e.getMessage());
    }

    /** Sobreposição por confirmar num shard em baixo: o voo não foi criado (consistência > disponibilidade). */
    @ExceptionHandler(OverlapCheckUnavailableException.class)
    public ProblemDetail overlapCheckUnavailable(OverlapCheckUnavailableException e) {
        ProblemDetail problem = problem(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
        problem.setProperty("unavailableReplicas", e.unavailableReplicas());
        return problem;
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ProblemDetail concurrentModification(ObjectOptimisticLockingFailureException e) {
        return problem(HttpStatus.CONFLICT, "The resource was modified concurrently. Reload it and retry.");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail integrity(DataIntegrityViolationException e) {
        return problem(HttpStatus.CONFLICT, "The resource already exists or violates a uniqueness rule.");
    }

    @ExceptionHandler(RemoteRejectionException.class)
    public ProblemDetail remoteRejection(RemoteRejectionException e) {
        HttpStatus status = HttpStatus.resolve(e.status());
        return problem(status == null ? HttpStatus.BAD_GATEWAY : status, e.getMessage());
    }

    @ExceptionHandler(DependencyUnavailableException.class)
    public ProblemDetail dependencyUnavailable(DependencyUnavailableException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    // BD desta réplica indisponível: 503 diz ao cliente que deve tentar outra réplica.
    @ExceptionHandler({DataAccessResourceFailureException.class, CannotCreateTransactionException.class})
    public ProblemDetail databaseUnavailable(Exception e) {
        log.warn("Database unavailable: {}", e.getMessage());
        return problem(HttpStatus.SERVICE_UNAVAILABLE,
                "This replica is temporarily unavailable. Please retry on another replica.");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail validation(MethodArgumentNotValidException e) {
        String detail = e.getBindingResult().getFieldErrors().stream()
                .map(err -> err.getField() + ": " + err.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return problem(HttpStatus.BAD_REQUEST, detail);
    }

    @ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class,
            MissingRequestHeaderException.class, MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class})
    public ProblemDetail badRequest(Exception e) {
        String detail = e instanceof HttpMessageNotReadableException ? "Malformed request body." : e.getMessage();
        return problem(HttpStatus.BAD_REQUEST, detail);
    }

    @ExceptionHandler(IllegalStateException.class)
    public ProblemDetail unprocessable(IllegalStateException e) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, e.getMessage());
    }

    private static ProblemDetail problem(HttpStatus status, String detail) {
        return ProblemDetail.forStatusAndDetail(status, detail);
    }
}
