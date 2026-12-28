package ro.rail.server.service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DelayEvent;
import ro.rail.common.model.TrainRun;

/**
 * Tot ce trebuie scris atomic după o întârziere manuală urmată de rezolvarea conflictelor: circulațiile
 * modificate, întârzierea introdusă de utilizator, conflictele apărute și capacitatea gărilor (reținută
 * în fiecare conflict la momentul detectării).
 *
 * @param manualEvent  întârzierea introdusă de utilizator
 * @param userId       utilizatorul care a introdus-o
 * @param changedRuns  circulațiile a căror stare s-a schimbat (starea finală, după conflicte); include trenul
 *                     întârziat manual și, eventual, alte trenuri întârziate de conflicte
 * @param conflicts    conflictele noi, în ordinea rezolvării
 * @param capacities   liniile fiecărei gări (id gară → linii)
 */
public record DelayChange(DelayEvent manualEvent, long userId, List<TrainRun> changedRuns,
                          List<Conflict> conflicts, Map<String, Integer> capacities) {

    public DelayChange {
        Objects.requireNonNull(manualEvent, "manualEvent");
        changedRuns = List.copyOf(Objects.requireNonNull(changedRuns, "changedRuns"));
        conflicts = List.copyOf(Objects.requireNonNull(conflicts, "conflicts"));
        capacities = Map.copyOf(Objects.requireNonNull(capacities, "capacities"));
    }
}