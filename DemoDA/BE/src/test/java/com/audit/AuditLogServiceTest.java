package com.audit;

import com.enums.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.DependencyInjectionTestExecutionListener;
import org.springframework.test.context.transaction.TransactionalTestExecutionListener;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(showSql = false, properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.datasource.url=jdbc:h2:mem:auditlogs;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(AuditLogService.class)
@TestExecutionListeners(listeners = {DependencyInjectionTestExecutionListener.class,
        TransactionalTestExecutionListener.class}, mergeMode = TestExecutionListeners.MergeMode.REPLACE_DEFAULTS)
class AuditLogServiceTest {
    @Autowired private AuditLogRepository repository;
    @Autowired private AuditLogService service;

    @BeforeEach
    void prepare() {
        repository.saveAllAndFlush(List.of(
                new AuditLog(1L, "P_1", Role.PRODUCER, "POST", "/api/producer/batches", null, 200),
                new AuditLog(2L, "Retailer A", Role.RETAILER, "GET", "/api/admin/users", null, 403),
                new AuditLog(null, null, null, "GET", "/api/admin/**", null, 401),
                new AuditLog(3L, "D1", Role.DISTRIBUTOR, "POST", "/api/distributor/batches/{batchId}/route", "batchId=27", 500)
        ));
    }

    @Test
    void combinesRoleKeywordAndOutcome() {
        var result = service.list("retailer", "RETAILER", AuditLogService.Outcome.REJECTED, 0, 20);
        assertEquals(1, result.totalElements());
        assertEquals(403, result.content().get(0).httpStatus());
        assertEquals(AuditLogService.Outcome.REJECTED, result.content().get(0).outcome());
    }

    @Test
    void filtersUnauthenticatedAndLiteralWildcardSearch() {
        assertEquals(1, service.list("", "UNAUTHENTICATED", null, 0, 20).totalElements());
        assertEquals(1, service.list("_", "", null, 0, 20).totalElements());
        assertEquals(0, service.list("%", "", null, 0, 20).totalElements());
        assertEquals(1, service.list("27", "", AuditLogService.Outcome.ERROR, 0, 20).totalElements());
    }

    @Test
    void paginatesAndRejectsInvalidSize() {
        var result = service.list("", "", null, 0, 2);
        assertEquals(4, result.totalElements());
        assertEquals(2, result.content().size());
        assertEquals(2, result.totalPages());
        assertTrue(result.content().get(0).id() > result.content().get(1).id());
        assertThrows(IllegalArgumentException.class, () -> service.list("", "", null, -1, 20));
        assertThrows(IllegalArgumentException.class, () -> service.list("", "", null, 0, 51));
        assertThrows(IllegalArgumentException.class, () -> service.list("", "BAD_ROLE", null, 0, 20));
    }
}
