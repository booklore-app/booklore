package org.booklore.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.booklore.model.dto.request.OwnershipUpdateRequest;
import org.booklore.model.dto.response.BookOwnershipUpdateResponse;
import org.booklore.service.book.BookOwnershipService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "Book Ownership", description = "Track whether physical books are owned, lent out, borrowed or gone")
@RestController
@RequestMapping("/api/v1/books/ownership")
public class BookOwnershipController {

    private final BookOwnershipService bookOwnershipService;

    public BookOwnershipController(BookOwnershipService bookOwnershipService) {
        this.bookOwnershipService = bookOwnershipService;
    }

    @Operation(summary = "Set the ownership status of physical books",
            description = "Applies one status, with optional person and dates for lent or borrowed books, to the physical books in the list. "
                    + "Books that are not physical are skipped. Returns the books that were updated.")
    @PostMapping
    @PreAuthorize("@securityUtil.canManageLibrary() or @securityUtil.isAdmin()")
    public List<BookOwnershipUpdateResponse> updateOwnership(@RequestBody OwnershipUpdateRequest request) {
        return bookOwnershipService.updateOwnership(request);
    }
}
