package org.booklore.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.booklore.model.dto.Book;
import org.booklore.model.dto.MagicShelf;
import org.booklore.model.dto.response.PageResponse;
import org.booklore.service.book.BookService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Magic shelf counts / book pages.
 *
 * Counts: most shelves are a single "filePath contains X" rule. For those we load
 * one lightweight projection (book id + file path, ~36k short rows) and evaluate
 * the substring in memory server-side; this replaces 450+ COUNT queries that each
 * joined book/file tables (22s cold). Shelves with any other rule fall back to
 * the database Specification path. Result cached for 10 minutes.
 *
 * Book pages: database Specification + pagination (no full-library DTO load).
 */
@Service
public class MagicShelfCountService {

    private static final long TTL_MS = 10 * 60 * 1000L;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final MagicShelfService magicShelfService;
    private final BookService bookService;

    private volatile Map<Long, Long> cache = null;
    private volatile long cachedAt = 0L;

    public MagicShelfCountService(MagicShelfService magicShelfService, BookService bookService) {
        this.magicShelfService = magicShelfService;
        this.bookService = bookService;
    }

    public Map<Long, Long> getCounts(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && cache != null && now - cachedAt < TTL_MS) {
            return cache;
        }
        synchronized (this) {
            now = System.currentTimeMillis();
            if (!force && cache != null && now - cachedAt < TTL_MS) {
                return cache;
            }
            Map<Long, Long> computed = compute();
            cache = computed;
            cachedAt = System.currentTimeMillis();
            return computed;
        }
    }

    public void invalidate() {
        cache = null;
        cachedAt = 0L;
    }

    /** Returns the needle if the filter is exactly one "filePath contains <text>" rule, else null. */
    private static String simplePathContains(String filterJson) {
        try {
            JsonNode group = MAPPER.readTree(filterJson);
            if (group == null || !group.path("rules").isArray() || group.path("rules").size() != 1) {
                return null;
            }
            if ("or".equalsIgnoreCase(group.path("join").asText("and"))) {
                return null;
            }
            JsonNode rule = group.path("rules").get(0);
            if ("group".equals(rule.path("type").asText(""))) {
                return null;
            }
            if (!"filePath".equals(rule.path("field").asText()) || !"contains".equals(rule.path("operator").asText())) {
                return null;
            }
            JsonNode v = rule.get("value");
            if (v == null || !v.isTextual() || v.asText().isBlank()) {
                return null;
            }
            return v.asText().toLowerCase();
        } catch (Exception e) {
            return null;
        }
    }

    private Map<Long, Long> compute() {
        List<MagicShelf> shelves = magicShelfService.getUserShelves();
        Map<Long, Long> counts = new LinkedHashMap<>();

        // books that need the DB fallback (non-simple rules)
        List<MagicShelf> complex = new ArrayList<>();
        Map<Long, String> needles = new HashMap<>();
        for (MagicShelf shelf : shelves) {
            String needle = shelf.getFilterJson() == null ? null : simplePathContains(shelf.getFilterJson());
            if (needle != null) {
                needles.put(shelf.getId(), needle);
            } else {
                complex.add(shelf);
            }
        }

        if (!needles.isEmpty()) {
            // book id -> lowercase path strings
            Map<Long, List<String>> byBook = new LinkedHashMap<>();
            List<Object[]> rows = bookService.getAllBookFilePaths();
            for (Object[] row : rows) {
                Long bookId = (Long) row[0];
                String sub = row[1] == null ? "" : row[1].toString();
                String name = row[2] == null ? "" : row[2].toString();
                byBook.computeIfAbsent(bookId, k -> new ArrayList<>(1)).add((sub + "/" + name).toLowerCase());
            }
            for (MagicShelf shelf : shelves) {
                String needle = needles.get(shelf.getId());
                if (needle == null) {
                    continue;
                }
                long count = 0;
                for (List<String> paths : byBook.values()) {
                    for (String p : paths) {
                        if (p.contains(needle)) {
                            count++;
                            break;
                        }
                    }
                }
                counts.put(shelf.getId(), count);
            }
        }

        for (MagicShelf shelf : complex) {
            long count = 0;
            try {
                count = bookService.countMagicShelfBooks(shelf.getFilterJson());
            } catch (Exception ignored) {
            }
            counts.put(shelf.getId(), count);
        }
        // preserve shelf order
        Map<Long, Long> ordered = new LinkedHashMap<>();
        for (MagicShelf shelf : shelves) {
            ordered.put(shelf.getId(), counts.getOrDefault(shelf.getId(), 0L));
        }
        return ordered;
    }

    /** Server-side filtered + paged book list for one magic shelf. */
    public PageResponse<Book> getShelfBooks(long shelfId, int page, int size) {
        MagicShelf shelf = magicShelfService.getShelf(shelfId);
        int p = Math.max(0, page);
        int s = Math.max(1, Math.min(size, 500));
        if (shelf == null || shelf.getFilterJson() == null) {
            return new PageResponse<>(List.of(), 0, p, s);
        }
        var result = bookService.getMagicShelfBooksPage(shelf.getFilterJson(), p, s);
        return new PageResponse<>(result.getContent(), result.getTotalElements(), p, s);
    }
}
