package com.audit;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/audit-logs")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AuditLogController {
    private final AuditLogService auditLogs;

    @GetMapping
    public AuditLogService.Page list(
            @RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "") String role,
            @RequestParam(defaultValue = "") String outcome,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        AuditLogService.Outcome selected = outcome.isBlank() ? null : AuditLogService.Outcome.valueOf(outcome);
        return auditLogs.list(keyword, role, selected, page, size);
    }
}
