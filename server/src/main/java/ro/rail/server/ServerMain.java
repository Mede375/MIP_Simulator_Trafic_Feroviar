package ro.rail.server;

import java.io.IOException;
import java.time.Clock;
import java.util.concurrent.CountDownLatch;

/**
 * Punctul de pornire al serverului: {@code java -jar server.jar [opțiuni]}; opțiunile sunt în
 * {@link ServerConfig#USAGE}. La primul start se dă {@code --init} (și un administrator), la
 * reinițializare {@code --reset}; la următoarele porniri datele rămân cele din baza de date.
 */
public final class ServerMain {

    private ServerMain() {
    }

    public static void main(String[] args) {
        System.exit(run(args));
    }

    /** Întoarce codul de ieșire doar dacă pornirea eșuează; la succes blochează până la oprirea procesului. */
    static int run(String[] args) {
        ServerConfig config;
        try {
            config = ServerConfig.parse(args, System.getenv());
        } catch (IllegalArgumentException e) {
            System.err.println("Eroare: " + e.getMessage());
            System.err.println(ServerConfig.USAGE);
            return 2;
        }
        if (config.help()) {
            System.out.println(ServerConfig.USAGE);
            return 0;
        }
        try {
            ServerApp app = ServerApp.create(config, Clock.systemDefaultZone());
            Runtime.getRuntime().addShutdownHook(new Thread(app::close, "server-shutdown"));
            app.start();
            System.out.println("Serverul rulează pe portul " + app.port() + " (baza: " + config.dbFile()
                    + "). Oprire: Ctrl+C.");
            new CountDownLatch(1).await();
            return 0;
        } catch (ServerApp.StartupException e) {
            System.err.println("Serverul nu a putut porni: " + e.getMessage());
            return 1;
        } catch (IOException e) {
            System.err.println("Nu pot deschide portul " + config.port() + ": " + e.getMessage());
            return 1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 0;
        }
    }
}