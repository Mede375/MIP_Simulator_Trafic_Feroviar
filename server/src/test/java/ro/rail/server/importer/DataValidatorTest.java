package ro.rail.server.importer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import ro.rail.server.importer.ImportBundle.StationData;
import ro.rail.server.importer.ImportBundle.StopData;
import ro.rail.server.importer.ImportBundle.TrainData;

class DataValidatorTest {

    private final DataValidator validator = new DataValidator();

    private static List<StationData> stations() {
        return List.of(new StationData("BRV", "Brașov", 4), new StationData("PRE", "Predeal", 3),
                new StationData("BUC", "București Nord", 8));
    }

    private static TrainData okTrain() {
        return new TrainData("IR1621", "Intercity", List.of(
                new StopData("BRV", null, "08:00"),
                new StopData("PRE", "08:25", "08:28"),
                new StopData("BUC", "10:30", null)));
    }

    private List<ValidationError> check(List<StationData> stations, TrainData... trains) {
        return validator.validate(new ImportBundle(stations, List.of(trains)));
    }

    private static boolean hasError(List<ValidationError> errors, String pathPart, String messagePart) {
        return errors.stream().anyMatch(e -> e.path().contains(pathPart) && e.message().contains(messagePart));
    }

    @Test
    void validDataHasNoErrors() {
        assertTrue(check(stations(), okTrain()).isEmpty());
    }

    @Test
    void trainNameIsOptional() {
        TrainData t = new TrainData("T1", null, okTrain().stops());
        assertTrue(check(stations(), t).isEmpty());
    }

    @Test
    void nullBundleIsAnError() {
        assertEquals(1, validator.validate(null).size());
    }

    @Test
    void duplicateStationIdAndNameAreReported() {
        List<StationData> s = List.of(new StationData("BRV", "Brașov", 4), new StationData("BRV", "Brașov", 2));
        List<ValidationError> errors = validator.validate(new ImportBundle(s, List.of()));
        assertTrue(hasError(errors, "id", "duplicat"));
        assertTrue(hasError(errors, "name", "duplicat"));
    }

    @Test
    void blankStationFieldsAndBadPlatformsAreReported() {
        List<StationData> s = List.of(new StationData(" ", "A", 1), new StationData("B", null, 1),
                new StationData("C", "C", 0), new StationData("D", "D", null));
        List<ValidationError> errors = validator.validate(new ImportBundle(s, List.of()));
        assertEquals(4, errors.size());
        assertTrue(hasError(errors, "platforms", "cel puțin un peron"));
        assertTrue(hasError(errors, "platforms", "lipsește"));
    }

    @Test
    void duplicateAndBlankTrainIdsAreReported() {
        List<ValidationError> errors = check(stations(), okTrain(), okTrain(),
                new TrainData("", null, okTrain().stops()));
        assertTrue(hasError(errors, "id", "duplicat"));
        assertTrue(hasError(errors, "id", "nu poate fi gol"));
    }

    @Test
    void routeNeedsAtLeastTwoStops() {
        TrainData t = new TrainData("T1", null, List.of(new StopData("BRV", null, "08:00")));
        assertTrue(hasError(check(stations(), t), "stops", "cel puțin 2 opriri"));
    }

    @Test
    void unknownStationIsReported() {
        TrainData t = new TrainData("T1", null, List.of(
                new StopData("BRV", null, "08:00"), new StopData("XXX", "09:00", null)));
        assertTrue(hasError(check(stations(), t), "stops[2].station", "inexistentă"));
    }

    @Test
    void repeatedStationInOneRouteIsReported() {
        TrainData t = new TrainData("T1", null, List.of(
                new StopData("BRV", null, "08:00"), new StopData("PRE", "08:30", "08:35"),
                new StopData("BRV", "09:00", null)));
        assertTrue(hasError(check(stations(), t), "stops[3].station", "de două ori"));
    }

    @Test
    void firstAndLastStopRulesAreChecked() {
        TrainData t = new TrainData("T1", null, List.of(
                new StopData("BRV", "07:50", "08:00"), new StopData("BUC", "10:00", "10:05")));
        List<ValidationError> errors = check(stations(), t);
        assertTrue(hasError(errors, "stops[1].arrival", "Prima oprire nu poate avea sosire"));
        assertTrue(hasError(errors, "stops[2].departure", "Ultima oprire nu poate avea plecare"));
    }

    @Test
    void missingTimesAreReported() {
        TrainData t = new TrainData("T1", null, List.of(
                new StopData("BRV", null, null), new StopData("PRE", null, "08:30"),
                new StopData("BUC", null, null)));
        List<ValidationError> errors = check(stations(), t);
        assertTrue(hasError(errors, "stops[1].departure", "trebuie să aibă plecare"));
        assertTrue(hasError(errors, "stops[2].arrival", "intermediară"));
        assertTrue(hasError(errors, "stops[3].arrival", "trebuie să aibă sosire"));
    }

    @Test
    void invalidTimeFormatsAreReported() {
        TrainData t = new TrainData("T1", null, List.of(
                new StopData("BRV", null, "8h00"), new StopData("PRE", "25:00", "08:60"),
                new StopData("BUC", "abc", null)));
        List<ValidationError> errors = check(stations(), t);
        assertEquals(4, errors.size());
        assertTrue(errors.stream().allMatch(e -> e.message().contains("Oră invalidă")));
    }

    @Test
    void arrivalAfterDepartureAtTheSameStopIsReported() {
        TrainData t = new TrainData("T1", null, List.of(
                new StopData("BRV", null, "08:00"), new StopData("PRE", "08:30", "08:20"),
                new StopData("BUC", "10:00", null)));
        assertTrue(hasError(check(stations(), t), "stops[2]", "după plecare"));
    }

    @Test
    void timeMustGrowStrictlyBetweenStops() {
        TrainData same = new TrainData("T1", null, List.of(
                new StopData("BRV", null, "08:00"), new StopData("BUC", "08:00", null)));
        TrainData back = new TrainData("T2", null, List.of(
                new StopData("BRV", null, "08:00"), new StopData("BUC", "07:30", null)));
        assertTrue(hasError(check(stations(), same), "stops[2].arrival", "strict după plecarea"));
        assertTrue(hasError(check(stations(), back), "stops[2].arrival", "strict după plecarea"));
    }

    @Test
    void arrivalEqualToDepartureAtSameStopIsAllowed() {
        TrainData t = new TrainData("T1", null, List.of(
                new StopData("BRV", null, "08:00"), new StopData("PRE", "08:30", "08:30"),
                new StopData("BUC", "09:00", null)));
        assertTrue(check(stations(), t).isEmpty());
    }

    @Test
    void reportsAllErrorsAtOnce() {
        List<StationData> s = new ArrayList<>(stations());
        s.add(new StationData("BRV", "Alt nume", 0));
        TrainData bad = new TrainData("T1", " ", List.of(new StopData("XXX", null, "99:99")));
        List<ValidationError> errors = check(s, bad);
        assertTrue(errors.size() >= 5, "erori: " + errors);
    }
}