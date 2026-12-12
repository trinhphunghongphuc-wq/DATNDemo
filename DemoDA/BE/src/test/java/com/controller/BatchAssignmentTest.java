package com.controller;

import com.repository.RecordRepository;
import com.service.BatchService;
import com.service.ProducerService;
import com.service.RecordService;
import com.service.VerifyService;
import com.service.impl.BatchSearchService;
import com.service.impl.ProducerPartnerService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BatchAssignmentTest {
    @ParameterizedTest
    @CsvSource({
            ", , 400",
            "11, , 400",
            ", 22, 400",
            "0, 22, 400",
            "11, -1, 400",
            "11, 22, 200"
    })
    void bothCreationEndpointsRequireTwoPartnerIds(
            Long distributorId, Long retailerId, int expectedStatus
    ) throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(
                new ProducerController(mock(ProducerService.class), mock(ProducerPartnerService.class),
                        mock(BatchSearchService.class)),
                new BatchController(mock(BatchService.class), mock(RecordService.class),
                        mock(VerifyService.class), mock(RecordRepository.class))
        ).build();

        var body = new ObjectMapper().createObjectNode();
        body.put("name", "Xoài");
        body.put("expiryDate", "2030-12-31");
        body.put("totalWeight", 100);
        body.putArray("records").addObject().put("recordType", "HARVEST").put("rawJson", "{}");
        if (distributorId != null) {
            body.put("distributorId", distributorId);
        }
        if (retailerId != null) {
            body.put("retailerId", retailerId);
        }

        mvc.perform(post("/api/producer/batches")
                        .principal(new TestingAuthenticationToken("producer", null, "ROLE_PRODUCER"))
                        .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                .andExpect(status().is(expectedStatus));
        mvc.perform(post("/api/batches")
                        .principal(new TestingAuthenticationToken("admin", null, "ROLE_ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                .andExpect(status().is(expectedStatus));
    }
}
