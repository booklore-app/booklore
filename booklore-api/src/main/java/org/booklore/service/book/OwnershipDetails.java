package org.booklore.service.book;

import org.booklore.model.enums.OwnershipStatus;

import java.time.LocalDate;
import java.util.Collection;

/** A checked, cleaned ownership status with the person and dates that belong to it. */
public record OwnershipDetails(OwnershipStatus status, String person, LocalDate since, LocalDate dueBack) {

    public static final int MAX_PERSON_LENGTH = 255;

    /**
     * Statuses without loan details lose any person and dates, so a book that comes back never keeps a stale
     * "lent to" note. For lent and borrowed books the person is optional, but the dates must make sense.
     *
     * @throws IllegalArgumentException with a message that can be shown to the person
     */
    public static OwnershipDetails of(OwnershipStatus status, String person, LocalDate since, LocalDate dueBack) {
        if (status == null) {
            throw new IllegalArgumentException("An ownership status is required");
        }
        if (!status.hasLoanDetails()) {
            return new OwnershipDetails(status, null, null, null);
        }
        String cleaned = person == null ? null : person.trim();
        if (cleaned != null && cleaned.isEmpty()) {
            cleaned = null;
        }
        if (cleaned != null && cleaned.length() > MAX_PERSON_LENGTH) {
            throw new IllegalArgumentException("The name is too long (at most " + MAX_PERSON_LENGTH + " characters)");
        }
        if (since != null && dueBack != null && dueBack.isBefore(since)) {
            throw new IllegalArgumentException("The due-back date cannot be before the date the book changed hands");
        }
        return new OwnershipDetails(status, cleaned, since, dueBack);
    }

    /** Admins may change any book; everyone else only books in a library they are assigned to. */
    public static boolean mayAccess(boolean admin, Collection<Long> assignedLibraryIds, Long bookLibraryId) {
        return admin || (bookLibraryId != null && assignedLibraryIds != null && assignedLibraryIds.contains(bookLibraryId));
    }
}
