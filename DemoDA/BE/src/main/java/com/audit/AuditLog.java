package com.audit;

import com.enums.Role;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "audit_logs")
@Getter
@NoArgsConstructor
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "actor_id")
    private Long actorId;

    @Column(name = "actor_username", length = 255)
    private String actorUsername;

    @Enumerated(EnumType.STRING)
    @Column(name = "actor_role", length = 30)
    private Role actorRole;

    @Column(nullable = false, length = 10)
    private String method;

    @Column(nullable = false, length = 255)
    private String route;

    @Column(length = 255)
    private String target;

    @Column(name = "http_status", nullable = false)
    private int httpStatus;

    public AuditLog(Long actorId, String actorUsername, Role actorRole,
                    String method, String route, String target, int httpStatus) {
        this.occurredAt = Instant.now();
        this.actorId = actorId;
        this.actorUsername = actorUsername;
        this.actorRole = actorRole;
        this.method = method;
        this.route = route;
        this.target = target;
        this.httpStatus = httpStatus;
    }
}
