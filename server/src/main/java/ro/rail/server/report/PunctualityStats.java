package ro.rail.server.report;

import java.util.Collection;
import ro.rail.common.model.RunStop;
import ro.rail.common.model.TrainRun;

/**
 * Indicatorii de punctualitate ai unui set de circulații.
 *
 * <p>Întârzierea unei circulații este cea de la destinație (sosirea efectivă minus cea planificată la
 * ultima oprire), la fel ca în răspunsurile către client. Un tren este punctual dacă întârzierea lui
 * este de cel mult {@value #PUNCTUAL_LIMIT_MINUTES} minute. Media este făcută pe toate circulațiile,
 * inclusiv pe cele punctuale. Fără nicio circulație, procentul și media sunt 0.
 *
 * @param trains          câte circulații s-au numărat
 * @param punctualTrains  câte dintre ele au întârziere de cel mult 5 minute
 * @param averageDelay    întârzierea medie la destinație, în minute
 * @param maxDelay        cea mai mare întârziere la destinație, în minute
 * @param conflicts       câte conflicte de capacitate s-au produs în perioadă
 */
public record PunctualityStats(int trains, int punctualTrains, double averageDelay, int maxDelay, int conflicts) {

    /** Pragul de punctualitate: un tren cu cel mult atâtea minute întârziere este considerat punctual. */
    public static final int PUNCTUAL_LIMIT_MINUTES = 5;

    public PunctualityStats {
        if (trains < 0 || punctualTrains < 0 || punctualTrains > trains) {
            throw new IllegalArgumentException(
                    "Număr de trenuri invalid: " + punctualTrains + " punctuale din " + trains);
        }
        if (conflicts < 0) {
            throw new IllegalArgumentException("Numărul de conflicte nu poate fi negativ: " + conflicts);
        }
    }

    /** Statistica unui set de circulații, cu numărul de conflicte al aceleiași perioade. */
    public static PunctualityStats of(Collection<TrainRun> runs, int conflicts) {
        int punctual = 0;
        long totalDelay = 0;
        int max = 0;
        for (TrainRun run : runs) {
            int delay = destinationDelay(run);
            if (delay <= PUNCTUAL_LIMIT_MINUTES) {
                punctual++;
            }
            totalDelay += delay;
            max = Math.max(max, delay);
        }
        double average = runs.isEmpty() ? 0.0 : (double) totalDelay / runs.size();
        return new PunctualityStats(runs.size(), punctual, average, max, conflicts);
    }

    /** Întârzierea circulației la destinație, în minute. */
    public static int destinationDelay(TrainRun run) {
        RunStop last = run.stops().get(run.stops().size() - 1);
        return last.delayMinutes();
    }

    /** Procentul trenurilor punctuale (0-100); 0 dacă nu există nicio circulație. */
    public double punctualPercent() {
        return trains == 0 ? 0.0 : 100.0 * punctualTrains / trains;
    }

    /** Trenurile care depășesc pragul de punctualitate. */
    public int lateTrains() {
        return trains - punctualTrains;
    }
}