package ro.rail.server.command;

import java.util.Objects;
import ro.rail.common.protocol.ErrorCode;

/** Eroare de aplicare cu un cod de protocol precis; {@link CommandDispatcher} o trimite clientului ca atare. */
public class CommandException extends RuntimeException {

    private final ErrorCode code;

    public CommandException(ErrorCode code, String message) {
        super(message);
        this.code = Objects.requireNonNull(code, "code");
    }

    public ErrorCode code() {
        return code;
    }

    public static CommandException validation(String message) {
        return new CommandException(ErrorCode.VALIDATION, message);
    }

    public static CommandException notFound(String message) {
        return new CommandException(ErrorCode.NOT_FOUND, message);
    }

    public static CommandException forbidden(String message) {
        return new CommandException(ErrorCode.FORBIDDEN, message);
    }
}