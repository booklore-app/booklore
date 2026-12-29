package org.booklore.service.book;

import org.booklore.config.security.service.AuthenticationService;
import org.booklore.exception.ApiError;
import org.booklore.model.dto.BookLoreUser;
import org.booklore.model.dto.Library;
import org.booklore.model.dto.request.OwnershipUpdateRequest;
import org.booklore.model.dto.response.BookOwnershipUpdateResponse;
import org.booklore.model.entity.BookEntity;
import org.booklore.repository.BookRepository;
import org.booklore.service.restriction.ContentRestrictionService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Tracks whether physical books are owned, lent out, borrowed, wished for, or gone.
 * The status belongs to the book (there is one physical copy), so it is the same for every user.
 */
@Service
public class BookOwnershipService {

    private final BookRepository bookRepository;
    private final AuthenticationService authenticationService;
    private final ContentRestrictionService contentRestrictionService;

    public BookOwnershipService(BookRepository bookRepository,
                                AuthenticationService authenticationService,
                                ContentRestrictionService contentRestrictionService) {
        this.bookRepository = bookRepository;
        this.authenticationService = authenticationService;
        this.contentRestrictionService = contentRestrictionService;
    }

    /**
     * Sets the status of every physical book in the request and returns what changed. Books that are not
     * physical are left alone, so the person can select a mix of books and only the physical ones are updated.
     */
    @Transactional
    public List<BookOwnershipUpdateResponse> updateOwnership(OwnershipUpdateRequest request) {
        if (request == null || request.bookIds() == null || request.bookIds().isEmpty()) {
            throw ApiError.INVALID_INPUT.createException("Select at least one book");
        }
        OwnershipDetails details;
        try {
            details = OwnershipDetails.of(request.status(), request.person(), request.since(), request.dueBack());
        } catch (IllegalArgumentException e) {
            throw ApiError.INVALID_INPUT.createException(e.getMessage());
        }

        BookLoreUser user = authenticationService.getAuthenticatedUser();
        List<BookEntity> books = bookRepository.findAllById(request.bookIds());
        requireAccess(user, books);

        List<BookEntity> changed = new ArrayList<>();
        List<BookOwnershipUpdateResponse> responses = new ArrayList<>();
        for (BookEntity book : books) {
            if (!Boolean.TRUE.equals(book.getIsPhysical())) {
                continue;
            }
            book.setOwnershipStatus(details.status());
            book.setOwnershipPerson(details.person());
            book.setOwnershipSince(details.since());
            book.setOwnershipDueBack(details.dueBack());
            changed.add(book);
            responses.add(new BookOwnershipUpdateResponse(book.getId(), details.status(), details.person(), details.since(), details.dueBack()));
        }
        bookRepository.saveAll(changed);
        return responses;
    }

    private void requireAccess(BookLoreUser user, List<BookEntity> books) {
        boolean admin = user.getPermissions() != null && user.getPermissions().isAdmin();
        if (admin) {
            return;
        }
        Set<Long> libraryIds = new HashSet<>();
        if (user.getAssignedLibraries() != null) {
            for (Library library : user.getAssignedLibraries()) {
                libraryIds.add(library.getId());
            }
        }
        for (BookEntity book : books) {
            Long bookLibraryId = book.getLibrary() == null ? null : book.getLibrary().getId();
            if (!OwnershipDetails.mayAccess(false, libraryIds, bookLibraryId)) {
                throw ApiError.FORBIDDEN.createException("You do not have access to one of these books");
            }
        }
        if (contentRestrictionService.applyRestrictions(books, user.getId()).size() != books.size()) {
            throw ApiError.FORBIDDEN.createException("You do not have access to one of these books");
        }
    }
}
