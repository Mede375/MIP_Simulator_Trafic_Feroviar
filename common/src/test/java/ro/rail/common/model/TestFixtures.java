package ro.rail.common.model;

import java.util.List;

/** Date de test comune pentru testele modelului. */
final class TestFixtures {

    private TestFixtures() {
    }

    static DayTime t(int h, int m) {
        return DayTime.of(h, m);
    }

    /** Traseu cu 3 opriri: 08:00 → 08:30/08:35 → 09:10. */
    static List<RouteStop> threeStops() {
        return List.of(
                new RouteStop(1, "A", null, t(8, 0)),
                new RouteStop(2, "B", t(8, 30), t(8, 35)),
                new RouteStop(3, "C", t(9, 10), null));
    }

    static Train train() {
        return new Train("T1", "IR 1501", threeStops());
    }
}