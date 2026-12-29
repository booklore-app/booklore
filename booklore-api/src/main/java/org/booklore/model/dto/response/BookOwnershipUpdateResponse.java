package org.booklore.model.dto.response;

import org.booklore.model.enums.OwnershipStatus;

import java.time.LocalDate;

/** The ownership fields of one book after an update. Field names match the Book DTO. */
public record BookOwnershipUpdateResponse(
        Long bookId,
        OwnershipStatus ownershipStatus,
        String ownershipPerson,
        LocalDate ownershipSince,
        LocalDate ownershipDueBack
) {
}
