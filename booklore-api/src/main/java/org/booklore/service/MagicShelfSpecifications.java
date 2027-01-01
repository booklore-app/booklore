package org.booklore.service;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Root;
import org.booklore.model.entity.BookEntity;
import org.booklore.model.entity.BookFileEntity;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;

/**
 * Translates a magic shelf filterJson rule tree into JPA Specifications so the
 * database does the filtering/counting (no full Book DTO load).
 */
public final class MagicShelfSpecifications {

    private MagicShelfSpecifications() {
    }

    public static Specification<BookEntity> build(JsonNode group) {
        if (group == null) {
            return (root, query, cb) -> cb.disjunction();
        }
        return toSpec(group);
    }

    private static Specification<BookEntity> toSpec(JsonNode group) {
        boolean isAnd = !"or".equalsIgnoreCase(group.path("join").asText("and"));
        JsonNode rules = group.get("rules");
        List<Specification<BookEntity>> specs = new ArrayList<>();
        if (rules != null && rules.isArray()) {
            for (JsonNode r : rules) {
                if ("group".equals(r.path("type").asText())) {
                    specs.add(toSpec(r));
                } else {
                    specs.add(ruleSpec(r));
                }
            }
        }
        if (specs.isEmpty()) {
            return isAnd ? (root, query, cb) -> cb.conjunction() : (root, query, cb) -> cb.disjunction();
        }
        Specification<BookEntity> s = specs.get(0);
        for (int i = 1; i < specs.size(); i++) {
            s = isAnd ? s.and(specs.get(i)) : s.or(specs.get(i));
        }
        return s;
    }

    private static Specification<BookEntity> ruleSpec(JsonNode r) {
        String field = r.path("field").asText("");
        String op = r.path("operator").asText("");
        List<String> vals = new ArrayList<>();
        JsonNode v = r.get("value");
        if (v != null && !v.isNull()) {
            if (v.isArray()) {
                for (JsonNode n : v) vals.add(n.asText("").toLowerCase());
            } else {
                vals.add(v.asText("").toLowerCase());
            }
        }

        return (root, query, cb) -> {
            Expression<String> expr = fieldExpr(root, cb, field);
            if (expr == null) {
                return cb.disjunction();
            }
            Expression<String> lower = cb.lower(expr);
            switch (op) {
                case "is_empty":
                    return cb.equal(cb.coalesce(lower, ""), "");
                case "is_not_empty":
                    return cb.notEqual(cb.coalesce(lower, ""), "");
                case "contains": {
                    jakarta.persistence.criteria.Predicate or = null;
                    for (String s : vals) {
                        if (s.isEmpty()) continue;
                        jakarta.persistence.criteria.Predicate p = cb.like(lower, "%" + s + "%");
                        or = or == null ? p : cb.or(or, p);
                    }
                    return or == null ? cb.disjunction() : or;
                }
                case "does_not_contain": {
                    jakarta.persistence.criteria.Predicate or = null;
                    for (String s : vals) {
                        if (s.isEmpty()) continue;
                        jakarta.persistence.criteria.Predicate p = cb.like(lower, "%" + s + "%");
                        or = or == null ? p : cb.or(or, p);
                    }
                    return or == null ? cb.conjunction() : cb.not(or);
                }
                case "equals": {
                    jakarta.persistence.criteria.Predicate or = null;
                    for (String s : vals) {
                        jakarta.persistence.criteria.Predicate p = cb.equal(lower, s);
                        or = or == null ? p : cb.or(or, p);
                    }
                    return or == null ? cb.disjunction() : or;
                }
                case "not_equals": {
                    jakarta.persistence.criteria.Predicate or = null;
                    for (String s : vals) {
                        jakarta.persistence.criteria.Predicate p = cb.equal(lower, s);
                        or = or == null ? p : cb.or(or, p);
                    }
                    return or == null ? cb.conjunction() : cb.not(or);
                }
                case "starts_with": {
                    jakarta.persistence.criteria.Predicate or = null;
                    for (String s : vals) {
                        jakarta.persistence.criteria.Predicate p = cb.like(lower, s + "%");
                        or = or == null ? p : cb.or(or, p);
                    }
                    return or == null ? cb.disjunction() : or;
                }
                case "ends_with": {
                    jakarta.persistence.criteria.Predicate or = null;
                    for (String s : vals) {
                        jakarta.persistence.criteria.Predicate p = cb.like(lower, "%" + s);
                        or = or == null ? p : cb.or(or, p);
                    }
                    return or == null ? cb.disjunction() : or;
                }
                default:
                    return cb.disjunction();
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static Expression<String> fieldExpr(Root<BookEntity> root, CriteriaBuilder cb, String field) {
        switch (field) {
            case "filePath": {
                Join<BookEntity, BookFileEntity> bf = root.join("bookFiles", JoinType.INNER);
                Expression<String> sub = cb.coalesce(bf.get("fileSubPath"), "");
                Expression<String> name = cb.coalesce(bf.get("fileName"), "");
                return cb.concat(cb.concat(sub, "/"), name);
            }
            case "fileName": {
                Join<BookEntity, BookFileEntity> bf = root.join("bookFiles", JoinType.INNER);
                return bf.get("fileName");
            }
            case "title": {
                Join<BookEntity, Object> md = root.join("metadata", JoinType.LEFT);
                return md.get("title");
            }
            case "language": {
                Join<BookEntity, Object> md = root.join("metadata", JoinType.LEFT);
                return md.get("language");
            }
            default:
                return null;
        }
    }
}