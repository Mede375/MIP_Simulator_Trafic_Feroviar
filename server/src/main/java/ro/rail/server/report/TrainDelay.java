package ro.rail.server.report;

import java.time.LocalDate;
import java.util.Objects;

/**
 * Un tren care a ajuns cu întârziere la destinație într-o anumită zi.
 *
 * @param trainName   numele trenului sau null dacă nu are
 * @param from        gara de plecare
 * @param to          gara de sosire
 * @param delay       întârzierea la destinație, în minute (pozitivă)
 * @param maxDelay    cea mai mare întârziere de pe traseu, în minute
 */
public record TrainDelay(LocalDate date, String trainId, String trainName, String from, String to,
                         int delay, int maxDelay) {

    public TrainDelay {
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
    }
}