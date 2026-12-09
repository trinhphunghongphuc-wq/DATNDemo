package com.audit;

import com.enums.Role;
import com.security.CustomUserDetails;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeMap;

@Component
@RequiredArgsConstructor
@Slf4j
public class AuditLogFilter extends OncePerRequestFilter {
    private static final String LOGIN_ACTOR = AuditLogFilter.class.getName() + ".loginActor";
    private static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> KNOWN_SCOPES = Set.of(
            "admin", "auth", "producer", "distributor", "retailer", "transport",
            "batches", "records", "verify", "return-cases", "wallet-anchors",
            "notifications", "company-profile", "dashboard", "blockchain",
            "products", "product-categories", "traceability"
    );
    private static final Set<String> EXACT_ROUTES = Set.of(
            "/api/admin/users", "/api/admin/batches", "/api/admin/records",
            "/api/admin/audit-logs", "/api/distributor/vehicles",
            "/api/auth/login", "/api/auth/register"
    );
    private static final Set<String> NUMERIC_TARGETS = Set.of(
            "id", "batchId", "retailUnitId", "vehicleId", "partnerId", "recordId", "userId"
    );
    private final AuditLogService logs;

    private record Actor(Long id, String username, Role role) {}

    // Only the successful login controller supplies this identity.
    public static void noteLogin(HttpServletRequest request, String username, String role) {
        request.setAttribute(LOGIN_ACTOR, new Actor(null, username, Role.valueOf(role)));
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !METHODS.contains(request.getMethod()) || !path(request).startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        boolean failed = false;
        try {
            chain.doFilter(request, response);
        } catch (ServletException | IOException | RuntimeException ex) {
            failed = true;
            throw ex;
        } finally {
            int status = response.getStatus();
            if (failed && status < 400) status = 500;
            // Log mutations and failed reads. Successful polling and QR reads are omitted.
            if (!"GET".equals(request.getMethod()) || status >= 400) {
                writeLog(request, status);
            }
        }
    }

    private void writeLog(HttpServletRequest request, int status) {
        try {
            Actor actor = actor(request);
            logs.record(new AuditLog(actor.id(), actor.username(), actor.role(),
                    request.getMethod(), route(request), target(request), status));
        } catch (RuntimeException ex) {
            // An audit storage failure must not replace the original HTTP outcome.
            log.warn("Audit log could not be persisted ({})", ex.getClass().getSimpleName());
        }
    }

    private Actor actor(HttpServletRequest request) {
        if (request.getAttribute(LOGIN_ACTOR) instanceof Actor loginActor) {
            return loginActor;
        }
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof CustomUserDetails user) {
            return new Actor(user.getId(), user.getUsername(), user.getRole());
        }
        return new Actor(null, null, null);
    }

    private String route(HttpServletRequest request) {
        // Matched controller templates are code-defined. Never persist arbitrary path values.
        Object matched = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (matched != null && matched.toString().startsWith("/api/")) {
            return matched.toString();
        }
        String uri = path(request);
        if (EXACT_ROUTES.contains(uri)) return uri;
        String scope = uri.substring("/api/".length()).split("/", 2)[0];
        return KNOWN_SCOPES.contains(scope) ? "/api/" + scope + "/**" : "/api/**";
    }

    private String target(HttpServletRequest request) {
        Object attribute = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (!(attribute instanceof Map<?, ?> variables)) return null;
        var targets = new TreeMap<String, String>();
        variables.forEach((key, value) -> {
            if (key instanceof String name && value instanceof String text
                    && NUMERIC_TARGETS.contains(name) && text.matches("[0-9]{1,19}")) {
                targets.put(name, text);
            }
            if ("stage".equals(key) && value instanceof String text
                    && Set.of("PRODUCER", "DISTRIBUTOR", "RETAILER").contains(text)) {
                targets.put("stage", text);
            }
        });
        var result = new StringJoiner(", ");
        targets.forEach((name, value) -> result.add(name + "=" + value));
        return result.length() == 0 ? null : result.toString();
    }

    private static String path(HttpServletRequest request) {
        return request.getRequestURI().substring(request.getContextPath().length());
    }
}
