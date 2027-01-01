package org.booklore.controller;

import org.booklore.model.dto.Book;
import org.booklore.model.dto.MagicShelf;
import org.booklore.model.dto.response.PageResponse;
import org.booklore.service.MagicShelfCountService;
import org.booklore.service.MagicShelfService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/magic-shelves")
@Tag(name = "Magic Shelves", description = "Endpoints for managing user-defined magic shelves")
public class MagicShelfController {

    private final MagicShelfService magicShelfService;
    private final MagicShelfCountService magicShelfCountService;

    public MagicShelfController(MagicShelfService magicShelfService, MagicShelfCountService magicShelfCountService) {
        this.magicShelfService = magicShelfService;
        this.magicShelfCountService = magicShelfCountService;
    }

    @Operation(summary = "Get all magic shelves for user", description = "Retrieve all magic shelves for the current user.")
    @ApiResponse(responseCode = "200", description = "Magic shelves returned successfully")
    @GetMapping
    public ResponseEntity<List<MagicShelf>> getAllForUser() {
        return ResponseEntity.ok(magicShelfService.getUserShelves());
    }

    @Operation(summary = "Get book counts for all magic shelves", description = "Cached server-side evaluation of every shelf filter.")
    @ApiResponse(responseCode = "200", description = "Magic shelf counts returned successfully")
    @GetMapping("/counts")
    public ResponseEntity<Map<Long, Long>> getCounts(
            @RequestParam(required = false, defaultValue = "false") boolean refresh) {
        return ResponseEntity.ok(magicShelfCountService.getCounts(refresh));
    }

    @Operation(summary = "Get books of a magic shelf (server-side filtered, paged)")
    @GetMapping("/{id}/books")
    public ResponseEntity<PageResponse<Book>> getShelfBooks(
            @PathVariable Long id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "200") int size) {
        return ResponseEntity.ok(magicShelfCountService.getShelfBooks(id, page, size));
    }

    @Operation(summary = "Get a magic shelf by ID", description = "Retrieve a specific magic shelf by its ID.")
    @ApiResponse(responseCode = "200", description = "Magic shelf returned successfully")
    @GetMapping("/{id}")
    public ResponseEntity<MagicShelf> getShelf(@Parameter(description = "ID of the magic shelf") @PathVariable Long id) {
        return ResponseEntity.ok(magicShelfService.getShelf(id));
    }

    @Operation(summary = "Create or update a magic shelf", description = "Create or update a magic shelf for the user.")
    @ApiResponse(responseCode = "200", description = "Magic shelf created/updated successfully")
    @PostMapping
    public ResponseEntity<MagicShelf> createUpdateShelf(@Parameter(description = "Magic shelf object") @Valid @RequestBody MagicShelf shelf) {
        MagicShelf saved = magicShelfService.createOrUpdateShelf(shelf);
        magicShelfCountService.invalidate();
        return ResponseEntity.ok(saved);
    }

    @Operation(summary = "Delete a magic shelf", description = "Delete a specific magic shelf by its ID.")
    @ApiResponse(responseCode = "204", description = "Magic shelf deleted successfully")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteShelf(@Parameter(description = "ID of the magic shelf") @PathVariable Long id) {
        magicShelfService.deleteShelf(id);
        magicShelfCountService.invalidate();
        return ResponseEntity.noContent().build();
    }
}