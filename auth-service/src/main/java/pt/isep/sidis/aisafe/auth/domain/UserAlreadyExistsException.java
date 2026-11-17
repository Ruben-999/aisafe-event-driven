package pt.isep.sidis.aisafe.auth.domain;

public class UserAlreadyExistsException extends RuntimeException {
    public UserAlreadyExistsException(Username username) {
        super("User already exists: " + username);
    }
}
