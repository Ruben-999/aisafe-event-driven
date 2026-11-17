package pt.isep.sidis.aisafe.messaging;

/**
 * Papel de uma instância no CQRS (Desenho §5.2), configurado em {@code aisafe.role}. A separação entre escrita e
 * leitura é uma decisão de implantação: o mesmo código corre num ou noutro papel.
 */
public enum AisafeRole {
    /** Escrita e leitura no mesmo processo (por omissão). */
    ALL,
    /** Só o lado de escrita: PostgreSQL, comandos, outbox. */
    COMMAND,
    /** Só o lado de leitura: projeções (MongoDB) e estado dos comandos (Redis). */
    QUERY;

    public boolean hasCommandSide() {
        return this != QUERY;
    }

    public boolean hasQuerySide() {
        return this != COMMAND;
    }
}
