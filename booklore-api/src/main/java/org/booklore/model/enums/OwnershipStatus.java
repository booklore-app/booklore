package org.booklore.model.enums;

/** Where a physical book is, for tracking a personal library. */
public enum OwnershipStatus {
    OWNED,
    LENT_OUT,
    BORROWED,
    WISHLIST,
    GIVEN_AWAY,
    SOLD,
    LOST;

    /** Lent and borrowed books also record who it is with, since when, and when it is due back. */
    public boolean hasLoanDetails() {
        return this == LENT_OUT || this == BORROWED;
    }
}
