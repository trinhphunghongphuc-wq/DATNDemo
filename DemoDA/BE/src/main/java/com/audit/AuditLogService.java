package com.audit;

import com.enums.Role;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class AuditLogService {
    private final AuditLogRepository logs;

    public enum Outcome {
        SUCCESS, REJECTED, ERROR;

        static Outcome fromStatus(int status) {
            if (status >= 500) return ERROR;
            if (status >= 400) return REJECTED;
            return SUCCESS;
        }
    }

    public record Entry(Long id, Instant occurredAt, Long actorId, String actorUsername,
                        Role actorRole, String method, String route, String target,
                        int httpStatus, Outcome outcome) {
        static Entry from(AuditLog log) {
            return new Entry(log.getId(), log.getOccurredAt(), log.getActorId(),
                    log.getActorUsername(), log.getActorRole(), log.getMethod(),
                    log.getRoute(), log.getTarget(), log.getHttpStatus(),
                    Outcome.fromStatus(log.getHttpStatus()));
        }
    }

    public record Page(List<Entry> content, int number, int size,
                       long totalElements, int totalPages) {}

    // Record the HTTP outcome after the business request finishes.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(AuditLog log) {
        logs.save(log);
    }

    @Transactional(readOnly = true)
    public Page list(String keyword, String role, Outcome outcome, int page, int size) {
        if (page < 0 || size < 1 || size > 50) {
            throw new IllegalArgumentException("page >= 0; size từ 1 đến 50");
        }
        String text = keyword == null ? "" : keyword.trim();
        if (text.length() > 200) {
            throw new IllegalArgumentException("Từ khóa tối đa 200 ký tự.");
        }
        Specification<AuditLog> spec = (root, query, cb) -> cb.conjunction();
        if (!text.isEmpty()) {
            String pattern = "%" + text.toLowerCase(Locale.ROOT)
                    .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            spec = spec.and((root, query, cb) -> cb.or(
                    cb.like(cb.lower(root.get("actorUsername")), pattern, '!'),
                    cb.like(cb.lower(root.get("method")), pattern, '!'),
                    cb.like(cb.lower(root.get("route")), pattern, '!'),
                    cb.like(cb.lower(root.get("target")), pattern, '!')
            ));
        }
        if (role != null && !role.isBlank()) {
            if ("UNAUTHENTICATED".equals(role)) {
                spec = spec.and((root, query, cb) -> cb.isNull(root.get("actorRole")));
            } else {
                Role selected = Role.valueOf(role);
                spec = spec.and((root, query, cb) -> cb.equal(root.get("actorRole"), selected));
            }
        }
        if (outcome != null) {
            spec = spec.and((root, query, cb) -> switch (outcome) {
                case SUCCESS -> cb.lt(root.<Integer>get("httpStatus"), 400);
                case REJECTED -> cb.between(root.<Integer>get("httpStatus"), 400, 499);
                case ERROR -> cb.ge(root.<Integer>get("httpStatus"), 500);
            });
        }
        var result = logs.findAll(spec, PageRequest.of(page, size,
                Sort.by(Sort.Direction.DESC, "occurredAt", "id")));
        return new Page(result.map(Entry::from).getContent(), result.getNumber(),
                result.getSize(), result.getTotalElements(), result.getTotalPages());
    }
}
