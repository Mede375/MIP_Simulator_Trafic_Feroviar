package ro.rail.server.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import ro.rail.common.model.DayOverflowException;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RunStop;
import ro.rail.common.model.TrainRun;

/**
 * Propagă o întârziere pe opririle următoare ale unei circulații.
 *
 * <p>Regula: o întârziere de {@code minutes} minute la oprirea {@code seq} se ADAUGĂ orelor efective
 * (sosire și plecare) ale opririlor {@code seq..n}. Toate se mută cu aceeași valoare, deci intervalele
 * planificate (staționarea într-o gară, durata dintre gări) se păstrează. Opririle dinainte de
 * {@code seq} rămân neschimbate, la fel și orele planificate. Întârzierile se acumulează: o a doua
 * întârziere se adaugă peste prima.
 *
 * <p>Dacă vreo oră efectivă ar depăși 23:59, se aruncă {@link DayOverflowException} și nu se întoarce
 * nimic (circulația primită nu se modifică niciodată: obiectele sunt imuabile).
 *
 * <p>Clasa nu are stare, deci e sigură la acces concurent.
 */
public final class DelayPropagator {

    /**
     * @param run     circulația de pornire (nu se modifică)
     * @param seq     oprirea la care apare întârzierea, 1..n
     * @param minutes minutele adăugate, strict pozitive
     * @return o circulație nouă, cu întârzierea propagată
     * @throws IllegalArgumentException dacă {@code seq} nu există în circulație sau {@code minutes <= 0}
     * @throws DayOverflowException     dacă o sosire sau o plecare ar depăși 23:59
     */
    public TrainRun propagate(TrainRun run, int seq, int minutes) {
        Objects.requireNonNull(run, "run");
        if (minutes <= 0) {
            throw new IllegalArgumentException("Întârzierea trebuie să fie pozitivă, primit: " + minutes);
        }
        if (seq < 1 || seq > run.stops().size()) {
            throw new IllegalArgumentException(
                    "Oprirea " + seq + " nu există; trenul " + run.train().id() + " are " + run.stops().size()
                            + " opriri");
        }
        List<RunStop> shifted = new ArrayList<>(run.stops().size());
        for (RunStop stop : run.stops()) {
            shifted.add(stop.seq() < seq ? stop : shift(stop, minutes));
        }
        return new TrainRun(run.train(), run.date(), shifted);
    }

    private static RunStop shift(RunStop stop, int minutes) {
        DayTime arrival = stop.actualArrival() == null ? null : stop.actualArrival().plus(minutes);
        DayTime departure = stop.actualDeparture() == null ? null : stop.actualDeparture().plus(minutes);
        return new RunStop(stop.seq(), stop.stationId(),
                stop.plannedArrival(), stop.plannedDeparture(), arrival, departure);
    }
}