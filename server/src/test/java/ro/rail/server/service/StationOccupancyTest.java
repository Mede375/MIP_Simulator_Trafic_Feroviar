package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import ro.rail.server.service.StationOccupancy.Occupation;

/** Modelul de ocupare a liniilor (docs/ocupare-linii-si-prioritate.md, secțiunile 2 și 3). */
class StationOccupancyTest {

    // ---- construire --------------------------------------------------------------------------

    @Test
    void aStationNeedsAtLeastOneLine() {
        assertThrows(IllegalArgumentException.class, () -> new StationOccupancy(0));
        assertThrows(IllegalArgumentException.class, () -> new StationOccupancy(-2));
        assertEquals(3, new StationOccupancy(3).lines());
    }

    // ---- firstFreeLine -----------------------------------------------------------------------

    @Test
    void anEmptyStationOffersLineOne() {
        assertEquals(OptionalInt.of(1), new StationOccupancy(2).firstFreeLine(600, 605));
    }

    @Test
    void firstFreeLineIsTheLowestFreeOne() {
        StationOccupancy s = new StationOccupancy(3);
        s.occupy(1, 600, 610);
        s.occupy(3, 600, 610);

        assertEquals(OptionalInt.of(2), s.firstFreeLine(605, 608));
    }

    @Test
    void aLowerLineIsPreferredOnceItIsFreeAgain() {
        StationOccupancy s = new StationOccupancy(2);
        s.occupy(1, 600, 610);

        assertEquals(OptionalInt.of(2), s.firstFreeLine(605, 615));
        assertEquals(OptionalInt.of(1), s.firstFreeLine(610, 615));
    }

    @Test
    void emptyWhenEveryLineIsBusyOnPartOfTheInterval() {
        StationOccupancy s = new StationOccupancy(2);
        s.occupy(1, 600, 610);
        s.occupy(2, 608, 620);

        assertEquals(OptionalInt.empty(), s.firstFreeLine(609, 612));
        assertEquals(OptionalInt.empty(), s.firstFreeLine(605, 625));
    }

    @Test
    void anOccupationInTheMiddleOfTheWantedIntervalBlocksIt() {
        StationOccupancy s = new StationOccupancy(1);
        s.occupy(1, 607, 612);

        assertEquals(OptionalInt.empty(), s.firstFreeLine(603, 608));
        assertEquals(OptionalInt.empty(), s.firstFreeLine(600, 620)); // o cuprinde complet
    }

    @Test
    void theBoundaryArrivalEqualsDepartureIsFree() {
        StationOccupancy s = new StationOccupancy(1);
        s.occupy(1, 600, 605);

        assertEquals(OptionalInt.of(1), s.firstFreeLine(605, 610)); // sosește când celălalt pleacă
        assertEquals(OptionalInt.of(1), s.firstFreeLine(595, 600)); // pleacă când celălalt sosește
        assertEquals(OptionalInt.empty(), s.firstFreeLine(604, 610));
    }

    @Test
    void firstFreeLineRejectsAnEmptyOrReversedInterval() {
        StationOccupancy s = new StationOccupancy(1);

        assertThrows(IllegalArgumentException.class, () -> s.firstFreeLine(600, 600));
        assertThrows(IllegalArgumentException.class, () -> s.firstFreeLine(610, 600));
    }

    @Test
    void firstFreeLineDoesNotChangeTheState() {
        StationOccupancy s = new StationOccupancy(1);

        s.firstFreeLine(600, 610);

        assertTrue(s.occupations(1).isEmpty());
    }

    // ---- occupy ------------------------------------------------------------------------------

    @Test
    void occupyRecordsTheInterval() {
        StationOccupancy s = new StationOccupancy(2);

        s.occupy(2, 600, 605);

        assertEquals(List.of(new Occupation(600, 605)), s.occupations(2));
        assertTrue(s.occupations(1).isEmpty());
    }

    @Test
    void twoOverlappingOccupationsOnTheSameLineAreRejected() {
        StationOccupancy s = new StationOccupancy(1);
        s.occupy(1, 600, 610);

        assertThrows(IllegalArgumentException.class, () -> s.occupy(1, 605, 615)); // peste final
        assertThrows(IllegalArgumentException.class, () -> s.occupy(1, 595, 601)); // peste început
        assertThrows(IllegalArgumentException.class, () -> s.occupy(1, 602, 604)); // înăuntru
        assertThrows(IllegalArgumentException.class, () -> s.occupy(1, 590, 620)); // o cuprinde
        assertThrows(IllegalArgumentException.class, () -> s.occupy(1, 600, 610)); // identică
        assertEquals(List.of(new Occupation(600, 610)), s.occupations(1)); // nimic nu s-a schimbat
    }

    @Test
    void adjacentOccupationsOnTheSameLineAreAccepted() {
        StationOccupancy s = new StationOccupancy(1);
        s.occupy(1, 600, 605);

        s.occupy(1, 605, 610);
        s.occupy(1, 595, 600);

        assertEquals(List.of(new Occupation(595, 600), new Occupation(600, 605), new Occupation(605, 610)),
                s.occupations(1));
    }

    @Test
    void occupationsStayInChronologicalOrderWhateverTheInsertionOrder() {
        StationOccupancy s = new StationOccupancy(1);
        s.occupy(1, 700, 705);
        s.occupy(1, 600, 605);
        s.occupy(1, 650, 655);

        assertEquals(List.of(600, 650, 700), s.occupations(1).stream().map(Occupation::from).toList());
    }

    @Test
    void sameIntervalOnDifferentLinesIsFine() {
        StationOccupancy s = new StationOccupancy(2);

        s.occupy(1, 600, 610);
        s.occupy(2, 600, 610);

        assertEquals(OptionalInt.empty(), s.firstFreeLine(600, 610));
    }

    @Test
    void occupyRejectsABadLineOrInterval() {
        StationOccupancy s = new StationOccupancy(2);

        assertThrows(IllegalArgumentException.class, () -> s.occupy(0, 600, 610));
        assertThrows(IllegalArgumentException.class, () -> s.occupy(3, 600, 610));
        assertThrows(IllegalArgumentException.class, () -> s.occupy(1, 610, 610));
        assertThrows(IllegalArgumentException.class, () -> s.occupy(1, 620, 610));
        assertTrue(s.occupations(1).isEmpty());
    }

    @Test
    void occupationsRejectsABadLineAndReturnsAnUnmodifiableCopy() {
        StationOccupancy s = new StationOccupancy(1);
        s.occupy(1, 600, 610);

        assertThrows(IllegalArgumentException.class, () -> s.occupations(2));
        assertThrows(UnsupportedOperationException.class, () -> s.occupations(1).add(new Occupation(1, 2)));
    }

    @Test
    void afterFirstFreeLineSucceedsOccupyOnThatLineAlwaysWorks() {
        StationOccupancy s = new StationOccupancy(2);
        int[][] wanted = {{600, 610}, {605, 615}, {610, 620}, {612, 618}, {615, 630}, {600, 601}};
        for (int[] w : wanted) {
            OptionalInt line = s.firstFreeLine(w[0], w[1]);
            if (line.isPresent()) {
                s.occupy(line.getAsInt(), w[0], w[1]); // nu aruncă
            }
        }
        for (int line = 1; line <= 2; line++) {
            List<Occupation> o = s.occupations(line);
            for (int i = 1; i < o.size(); i++) {
                assertTrue(o.get(i - 1).to() <= o.get(i).from(), "suprapunere pe linia " + line);
            }
        }
    }

    // ---- earliestRelease ---------------------------------------------------------------------

    @Test
    void earliestReleaseIsFromWhenALineIsFree() {
        StationOccupancy s = new StationOccupancy(2);
        s.occupy(1, 600, 610);

        assertEquals(605, s.earliestRelease(605)); // linia 2 e liberă
        assertEquals(500, new StationOccupancy(1).earliestRelease(500));
    }

    @Test
    void earliestReleaseWaitsForTheFirstLineToFree() {
        StationOccupancy s = new StationOccupancy(2);
        s.occupy(1, 600, 610);
        s.occupy(2, 603, 608);

        assertEquals(608, s.earliestRelease(604));
    }

    @Test
    void earliestReleaseOnTheBoundaryIsImmediate() {
        StationOccupancy s = new StationOccupancy(1);
        s.occupy(1, 600, 605);

        assertEquals(605, s.earliestRelease(605));
        assertEquals(605, s.earliestRelease(600));
    }

    @Test
    void earliestReleaseFollowsAChainOfConsecutiveOccupations() {
        StationOccupancy s = new StationOccupancy(1);
        s.occupy(1, 600, 605);
        s.occupy(1, 605, 610);
        s.occupy(1, 610, 620);

        assertEquals(620, s.earliestRelease(601));
    }

    @Test
    void earliestReleaseSkipsAFreeGapOnlyIfAnotherLineIsFreeThere() {
        StationOccupancy s = new StationOccupancy(2);
        s.occupy(1, 600, 610);
        s.occupy(2, 600, 604);
        s.occupy(2, 604, 612);

        assertEquals(610, s.earliestRelease(601));
    }

    @Test
    void earliestReleaseCanExceedTheEndOfTheDay() {
        StationOccupancy s = new StationOccupancy(1);
        s.occupy(1, 1430, 1445);

        assertEquals(1445, s.earliestRelease(1435));
    }

    @Test
    void theResolverLoopFindsTheGapThatFitsTheWholeStay() {
        // exemplul F din document: capacitate 1, A [600,605) și C [607,612); B vrea [603,608)
        StationOccupancy s = new StationOccupancy(1);
        s.occupy(1, 600, 605);
        s.occupy(1, 607, 612);
        int duration = 5;

        int t = s.earliestRelease(603);
        while (s.firstFreeLine(t, t + duration).isEmpty()) {
            t = s.earliestRelease(t + 1);
        }

        assertEquals(612, t);
        assertEquals(9, t - 603);
        assertFalse(s.firstFreeLine(t, t + duration).isEmpty());
    }
}