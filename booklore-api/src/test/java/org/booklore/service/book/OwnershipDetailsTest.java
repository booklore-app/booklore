package org.booklore.service.book;

import org.booklore.model.enums.OwnershipStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OwnershipDetailsTest {

    private static final LocalDate LENT = LocalDate.of(2026, 11, 3);
    private static final LocalDate DUE = LocalDate.of(2026, 11, 17);

    @Test
    void onlyLentAndBorrowedBooksHaveLoanDetails() {
        for (OwnershipStatus status : OwnershipStatus.values()) {
            boolean expected = status == OwnershipStatus.LENT_OUT || status == OwnershipStatus.BORROWED;
            assertEquals(expected, status.hasLoanDetails(), status.name());
        }
    }

    @Test
    void everyOtherStatusDropsThePersonAndDates() {
        for (OwnershipStatus status : List.of(OwnershipStatus.OWNED, OwnershipStatus.WISHLIST,
                OwnershipStatus.GIVEN_AWAY, OwnershipStatus.SOLD, OwnershipStatus.LOST)) {
            OwnershipDetails details = OwnershipDetails.of(status, "Anna", LENT, DUE);
            assertEquals(status, details.status());
            assertNull(details.person(), status.name());
            assertNull(details.since(), status.name());
            assertNull(details.dueBack(), status.name());
        }
    }

    @Test
    void aBookThatComesBackLosesItsOldLoanNote() {
        OwnershipDetails details = OwnershipDetails.of(OwnershipStatus.OWNED, "Anna", LENT, DUE);
        assertEquals(new OwnershipDetails(OwnershipStatus.OWNED, null, null, null), details);
    }

    @Test
    void lentAndBorrowedBooksKeepTheirDetails() {
        OwnershipDetails lent = OwnershipDetails.of(OwnershipStatus.LENT_OUT, "Anna", LENT, DUE);
        assertEquals(new OwnershipDetails(OwnershipStatus.LENT_OUT, "Anna", LENT, DUE), lent);
        OwnershipDetails borrowed = OwnershipDetails.of(OwnershipStatus.BORROWED, "City Library", LENT, null);
        assertEquals(new OwnershipDetails(OwnershipStatus.BORROWED, "City Library", LENT, null), borrowed);
    }

    @Test
    void thePersonIsOptionalAndTidied() {
        assertEquals("Anna Lee", OwnershipDetails.of(OwnershipStatus.LENT_OUT, "  Anna Lee \n", null, null).person());
        assertNull(OwnershipDetails.of(OwnershipStatus.LENT_OUT, "   ", null, null).person());
        assertNull(OwnershipDetails.of(OwnershipStatus.LENT_OUT, null, null, null).person());
    }

    @Test
    void theNameLengthLimitIsExact() {
        String longest = "x".repeat(OwnershipDetails.MAX_PERSON_LENGTH);
        assertEquals(longest, OwnershipDetails.of(OwnershipStatus.LENT_OUT, longest, null, null).person());
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> OwnershipDetails.of(OwnershipStatus.LENT_OUT, longest + "x", null, null));
        assertTrue(e.getMessage().contains("too long"));
    }

    @Test
    void theLimitCountsTheTrimmedName() {
        String padded = " ".repeat(10) + "x".repeat(OwnershipDetails.MAX_PERSON_LENGTH) + " ".repeat(10);
        assertEquals(OwnershipDetails.MAX_PERSON_LENGTH,
                OwnershipDetails.of(OwnershipStatus.LENT_OUT, padded, null, null).person().length());
    }

    @Test
    void theDueDateCannotBeBeforeTheDateItChangedHands() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> OwnershipDetails.of(OwnershipStatus.LENT_OUT, "Anna", DUE, LENT));
        assertTrue(e.getMessage().contains("due-back"));
    }

    @Test
    void sameDayAndSingleDatesAreFine() {
        OwnershipDetails.of(OwnershipStatus.LENT_OUT, "Anna", LENT, LENT);
        OwnershipDetails.of(OwnershipStatus.LENT_OUT, "Anna", LENT, null);
        OwnershipDetails.of(OwnershipStatus.LENT_OUT, "Anna", null, DUE);
    }

    @Test
    void aBackwardsDateIsIgnoredWhenTheStatusHasNoDates() {
        // nothing to validate: the dates are dropped anyway
        OwnershipDetails.of(OwnershipStatus.SOLD, "x", DUE, LENT);
    }

    @Test
    void aStatusIsRequired() {
        assertThrows(IllegalArgumentException.class, () -> OwnershipDetails.of(null, "Anna", LENT, DUE));
    }

    @Test
    void adminsMayChangeAnyBook() {
        assertTrue(OwnershipDetails.mayAccess(true, Set.of(), 5L));
        assertTrue(OwnershipDetails.mayAccess(true, null, null));
    }

    @Test
    void othersMayOnlyChangeBooksInTheirOwnLibraries() {
        assertTrue(OwnershipDetails.mayAccess(false, Set.of(1L, 2L), 2L));
        assertFalse(OwnershipDetails.mayAccess(false, Set.of(1L, 2L), 3L));
        assertFalse(OwnershipDetails.mayAccess(false, Set.of(), 1L));
        assertFalse(OwnershipDetails.mayAccess(false, null, 1L));
        assertFalse(OwnershipDetails.mayAccess(false, Set.of(1L), null));
    }
}
