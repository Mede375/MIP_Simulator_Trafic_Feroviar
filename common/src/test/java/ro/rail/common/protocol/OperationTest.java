package ro.rail.common.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class OperationTest {

    @Test
    void fromStringFindsAnOperationIgnoringCaseAndSpaces() {
        assertEquals(Operation.ADD_DELAY, Operation.fromString("ADD_DELAY"));
        assertEquals(Operation.LOGIN, Operation.fromString("  login "));
    }

    @Test
    void unknownOrMissingOperationIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> Operation.fromString("FLY_TRAIN"));
        assertThrows(IllegalArgumentException.class, () -> Operation.fromString(""));
        assertThrows(IllegalArgumentException.class, () -> Operation.fromString(null));
    }
}