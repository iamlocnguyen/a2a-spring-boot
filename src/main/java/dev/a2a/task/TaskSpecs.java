package dev.a2a.task;

import java.util.Locale;
import org.springframework.data.jpa.domain.Specification;

/**
 * Composable JPA Specifications for filtering tasks safely.
 */
public final class TaskSpecs {

    private TaskSpecs() {
    }

    public static Specification<Task> filterBy(TaskStatus status, TaskPriority priority, String query) {
        Specification<Task> spec = (root, criteriaQuery, cb) -> cb.conjunction();
        if (status != null) {
            spec = spec.and((root, cq, cb) -> cb.equal(root.get("status"), status));
        }
        if (priority != null) {
            spec = spec.and((root, cq, cb) -> cb.equal(root.get("priority"), priority));
        }
        if (query != null && !query.trim().isEmpty()) {
            String escaped = escapeLikePattern(query.trim().toLowerCase(Locale.ROOT));
            String pattern = "%" + escaped + "%";
            spec = spec.and((root, cq, cb) -> cb.or(
                    cb.like(cb.lower(root.get("title")), pattern, '\\'),
                    cb.like(cb.lower(cb.coalesce(root.get("description"), "")), pattern, '\\')
            ));
        }
        return spec;
    }

    private static String escapeLikePattern(String input) {
        return input
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
