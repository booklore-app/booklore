package org.booklore.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.booklore.model.dto.Book;
import org.booklore.model.dto.BookFile;
import org.booklore.model.dto.BookMetadata;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Server-side evaluator for magic shelf filterJson (lite book view).
 */
@Component
public class MagicShelfRuleEvaluator {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Precomputed lowercase values for one book (avoids re-lowercasing per rule). */
    public record LiteBook(String filePath, String fileName, String title, String language,
                           String authors, String library) {}

    public JsonNode parse(String filterJson) {
        try {
            return MAPPER.readTree(filterJson);
        } catch (Exception e) {
            return null;
        }
    }

    private static String lower(String s) {
        return s == null ? null : s.toLowerCase();
    }

    public LiteBook toLite(Book book) {
        BookFile pf = book.getPrimaryFile();
        BookMetadata md = book.getMetadata();
        String authors = null;
        if (md != null && md.getAuthors() != null) {
            authors = String.join("\n", md.getAuthors()).toLowerCase();
        }
        return new LiteBook(
                pf != null ? lower(pf.getFilePath()) : null,
                pf != null ? lower(pf.getFileName()) : null,
                md != null ? lower(md.getTitle()) : null,
                md != null ? lower(md.getLanguage()) : null,
                authors,
                book.getLibraryId() != null ? String.valueOf(book.getLibraryId()) : null);
    }

    public boolean matches(LiteBook book, JsonNode group) {
        if (group == null) return false;
        return evalGroup(book, group);
    }

    private boolean evalGroup(LiteBook book, JsonNode group) {
        JsonNode rules = group.get("rules");
        if (rules == null || !rules.isArray()) return false;
        boolean isAnd = !"or".equalsIgnoreCase(group.path("join").asText("and"));
        if (rules.isEmpty()) return isAnd;
        for (JsonNode rule : rules) {
            boolean value = "group".equals(rule.path("type").asText())
                    ? evalGroup(book, rule)
                    : evalRule(book, rule);
            if (isAnd && !value) return false;
            if (!isAnd && value) return true;
        }
        return isAnd;
    }

    private boolean evalRule(LiteBook book, JsonNode rule) {
        String field = rule.path("field").asText("");
        String op = rule.path("operator").asText("");
        String value = fieldValue(book, field);
        if (value == null) {
            value = "";
        }

        List<String> ruleValues = new ArrayList<>();
        JsonNode v = rule.get("value");
        if (v != null && !v.isNull()) {
            if (v.isArray()) {
                for (JsonNode n : v) ruleValues.add(n.asText("").toLowerCase());
            } else {
                ruleValues.add(v.asText("").toLowerCase());
            }
        }

        switch (op) {
            case "is_empty":
                return value.isBlank();
            case "is_not_empty":
                return !value.isBlank();
            case "contains":
                for (String r : ruleValues) if (!r.isEmpty() && value.contains(r)) return true;
                return false;
            case "does_not_contain":
                for (String r : ruleValues) if (!r.isEmpty() && value.contains(r)) return false;
                return true;
            case "equals":
                for (String r : ruleValues) if (value.equals(r)) return true;
                return false;
            case "not_equals":
                for (String r : ruleValues) if (value.equals(r)) return false;
                return true;
            case "starts_with":
                for (String r : ruleValues) if (value.startsWith(r)) return true;
                return false;
            case "ends_with":
                for (String r : ruleValues) if (value.endsWith(r)) return true;
                return false;
            case "includes_any":
                for (String r : ruleValues) if (value.equals(r)) return true;
                return false;
            case "includes_all":
                for (String r : ruleValues) if (!value.equals(r)) return false;
                return true;
            case "excludes_all":
                for (String r : ruleValues) if (value.equals(r)) return false;
                return true;
            default:
                return false;
        }
    }

    private String fieldValue(LiteBook book, String field) {
        return switch (field) {
            case "filePath" -> book.filePath();
            case "fileName" -> book.fileName();
            case "title" -> book.title();
            case "language" -> book.language();
            case "authors" -> book.authors();
            case "library" -> book.library();
            default -> null;
        };
    }
}