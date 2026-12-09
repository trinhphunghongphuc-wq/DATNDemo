package com.audit;

import com.entity.User;
import com.enums.Role;
import com.security.CustomUserDetails;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuditLogFilterTest {
    private final AuditLogService logs = mock(AuditLogService.class);
    private final AuditLogFilter filter = new AuditLogFilter(logs);

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void recordsSuccessfulWriteWithTrustedIdentityAndRoute() throws Exception {
        authenticate(Role.PRODUCER);
        var request = new MockHttpServletRequest("POST", "/api/producer/batches/27/records");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/producer/batches/{batchId}/records");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("batchId", "27"));
        request.setContent("{\"privateData\":true,\"rawJson\":\"secret\"}".getBytes());
        request.addHeader("Authorization", "Bearer sensitive-token");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> response.setStatus(200));

        var event = captured();
        assertEquals(7L, event.getActorId());
        assertEquals("audit-user", event.getActorUsername());
        assertEquals(Role.PRODUCER, event.getActorRole());
        assertEquals("/api/producer/batches/{batchId}/records", event.getRoute());
        assertEquals("batchId=27", event.getTarget());
        assertEquals(200, event.getHttpStatus());
    }

    @Test
    void recordsForbiddenReadForAuthenticatedUser() throws Exception {
        authenticate(Role.RETAILER);
        var request = new MockHttpServletRequest("GET", "/api/admin/users");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> response.setStatus(403));
        var event = captured();
        assertEquals(Role.RETAILER, event.getActorRole());
        assertEquals("/api/admin/users", event.getRoute());
        assertEquals(403, event.getHttpStatus());
    }

    @Test
    void redactsUnmatchedDynamicPathsAndDoesNotTrustIdentityFromInput() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/admin/arbitrary-secret");
        request.setQueryString("token=secret");
        request.addHeader("X-User", "ADMIN");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> response.setStatus(401));
        var event = captured();
        assertNull(event.getActorUsername());
        assertNull(event.getActorRole());
        assertNull(event.getTarget());
        assertEquals("/api/admin/**", event.getRoute());
        assertEquals(401, event.getHttpStatus());
    }

    @Test
    void successfulLoginUsesVerifiedResponseIdentity() throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/auth/login");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> {
            AuditLogFilter.noteLogin(request, "verified-user", "DISTRIBUTOR");
            response.setStatus(200);
        });
        assertEquals("verified-user", captured().getActorUsername());
    }

    @Test
    void successfulGetAndOptionsDoNotCreateAuditEntries() throws Exception {
        for (String method : new String[]{"GET", "OPTIONS"}) {
            var request = new MockHttpServletRequest(method, "/api/admin/audit-logs");
            var response = new MockHttpServletResponse();
            filter.doFilter(request, response, (req, res) -> response.setStatus(200));
        }
        verifyNoInteractions(logs);
    }

    @Test
    void auditStorageFailureLeavesBusinessResponseAlone() throws Exception {
        doThrow(new IllegalStateException("test storage failure")).when(logs).record(any());
        var request = new MockHttpServletRequest("POST", "/api/auth/login");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> response.setStatus(200));
        assertEquals(200, response.getStatus());
    }

    private AuditLog captured() {
        ArgumentCaptor<AuditLog> log = ArgumentCaptor.forClass(AuditLog.class);
        verify(logs).record(log.capture());
        return log.getValue();
    }

    private void authenticate(Role role) {
        User user = new User();
        user.setId(7L);
        user.setUsername("audit-user");
        user.setPassword("test-hash");
        user.setRole(role);
        user.setEnabled(true);
        var principal = new CustomUserDetails(user);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
