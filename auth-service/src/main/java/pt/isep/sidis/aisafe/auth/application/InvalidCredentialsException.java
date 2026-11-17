package pt.isep.sidis.aisafe.auth.application;

/** Mensagem genérica de propósito: não revela se o utilizador existe, se a password está errada ou se está desativado. */
public class InvalidCredentialsException extends RuntimeException {
    public InvalidCredentialsException() {
        super("Invalid credentials.");
    }
}
