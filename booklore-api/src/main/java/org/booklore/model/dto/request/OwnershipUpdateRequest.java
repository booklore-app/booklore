package org.booklore.model.dto.request;

import org.booklore.model.enums.OwnershipStatus;

import java.time.LocalDate;
import java.util.List;

/**
 * Sets the ownership status of one or more physical books. The person and dates are only kept for
 * statuses that have them (lent out, borrowed) and are cleared for every other status.
 */
public record OwnershipUpdateRequest(
        List<Long> bookIds,
        OwnershipStatus status,
        String person,
        LocalDate since,
        LocalDate dueBack
) {
}
