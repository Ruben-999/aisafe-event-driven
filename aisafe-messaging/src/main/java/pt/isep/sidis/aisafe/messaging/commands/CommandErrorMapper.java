package pt.isep.sidis.aisafe.messaging.commands;

/**
 * Traduz a exceção lançada por um {@link CommandHandler} para o código HTTP da recusa. Cada serviço pode declarar o
 * seu (para as suas exceções de domínio: 404, 409, ...). Devolver {@code null} para falhas <b>transitórias</b>
 * (ex. BD em baixo): nesse caso o comando não é recusado, volta à fila e é tentado outra vez.
 */
@FunctionalInterface
public interface CommandErrorMapper {

    record Rejection(int httpStatus, String message) {}

    Rejection map(Throwable error);

    /** Mapeamento por omissão: 400 para argumentos inválidos, 422 para regras de negócio, 409 para concorrência. */
    static CommandErrorMapper defaults() {
        return error -> {
            if (error instanceof CommandRejectedException r) return new Rejection(r.httpStatus(), r.getMessage());
            if (error instanceof IllegalArgumentException) return new Rejection(400, error.getMessage());
            if (error instanceof IllegalStateException) return new Rejection(422, error.getMessage());
            if (error.getClass().getSimpleName().contains("OptimisticLocking")) {
                return new Rejection(409, "The resource was modified concurrently. Reload it and retry.");
            }
            if (error.getClass().getName().startsWith("org.springframework.dao.")
                    || error.getClass().getName().startsWith("org.springframework.transaction.")) {
                return error.getClass().getSimpleName().contains("Integrity")
                        ? new Rejection(409, "The resource already exists or violates a uniqueness rule.")
                        : null; // BD indisponível: transitório
            }
            return new Rejection(500, error.toString());
        };
    }
}
