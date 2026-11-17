package pt.isep.sidis.aisafe.auth.domain;

public class UserNotFoundException extends RuntimeException {
    public UserNotFoundException(Username username) {
        super("User not found: " + username);
    }
}
