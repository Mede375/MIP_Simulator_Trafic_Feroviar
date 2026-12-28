package ro.rail.server.net;

import ro.rail.common.protocol.Request;
import ro.rail.common.protocol.Response;

/**
 * Ce face serverul cu o cerere validă din punct de vedere al protocolului. Implementarea
 * (în T11, {@code CommandDispatcher}) verifică sesiunea și permisiunile și execută operația.
 *
 * <p>{@link #process} se apelează pe firul conexiunii; mai multe conexiuni rulează simultan, deci
 * implementarea trebuie să fie sigură la accesul concurent.
 */
public interface RequestProcessor {

    /**
     * Procesează o cerere. Nu trebuie să arunce excepții pentru erori de aplicare: acelea se întorc ca
     * {@link Response#error}. O excepție neprevăzută devine {@code INTERNAL_ERROR}, iar conexiunea rămâne deschisă.
     */
    Response process(Request request, ClientConnection connection);

    /**
     * Apelat exact o dată când conexiunea se încheie (LOGOUT, deconectare, eroare, oprirea serverului).
     * Aici se invalidează sesiunea legată de conexiune.
     */
    default void onDisconnect(ClientConnection connection) {
    }
}