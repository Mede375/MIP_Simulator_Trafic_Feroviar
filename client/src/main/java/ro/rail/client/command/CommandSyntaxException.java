package ro.rail.client.command;

/** Comandă scrisă greșit; mesajul spune ce nu e bine și cum se scrie corect. Se respinge local, fără server. */
public class CommandSyntaxException extends Exception {

    public CommandSyntaxException(String message) {
        super(message);
    }
}