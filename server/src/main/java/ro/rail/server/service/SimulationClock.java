package ro.rail.server.service;

import java.time.Clock;
import ro.rail.common.model.DayTime;

/**
 * Ora curentă a simulării (în cadrul zilei de circulație, 00:00–23:59).
 *
 * <p>Interfața există ca ceasul să poată fi înlocuit în teste: {@link ManualSimulationClock} are o oră
 * fixă, controlată de test, iar {@link #system()} urmărește ceasul real al serverului.
 * Implementările trebuie să fie sigure la acces concurent.
 */
public interface SimulationClock {

    /** Ora curentă a simulării. */
    DayTime now();

    /** Mută ceasul simulării la ora dată (de exemplu pentru demonstrații sau la trecerea în ziua următoare). */
    void setNow(DayTime time);

    /** Ceasul real al serverului, în fusul orar al sistemului. */
    static SimulationClock system() {
        return new SystemSimulationClock(Clock.systemDefaultZone());
    }
}