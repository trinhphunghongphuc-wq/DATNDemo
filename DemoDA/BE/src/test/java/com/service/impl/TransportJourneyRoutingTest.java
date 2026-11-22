package com.service.impl;

import com.dto.user.distributor.TransportRouteRequest;
import com.dto.user.distributor.TransportRouteRequest.Mode;
import com.dto.user.distributor.TransportRouteRequest.Waypoint;
import com.entity.Batch;
import com.enums.BatchStatus;
import com.enums.Role;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.repository.BatchRepository;
import com.repository.RecordRepository;
import com.security.CustomUserDetails;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class TransportJourneyRoutingTest {
    private static final String DOMESTIC_COORDINATES = "105.834200,21.027800;106.629700,10.823100";
    private static final String IMPORT_COORDINATES = "104.928200,11.556400;106.629700,10.823100";
    private static final String DIRECT_LINE = "[[105.8342,21.0278],[106.6297,10.8231]]";

    private final BatchRepository batches = mock(BatchRepository.class);
    private final CustomUserDetails distributor = mock(CustomUserDetails.class);
    private final Batch batch = new Batch();
    private MockRestServiceServer osrm;
    private TransportJourneyService journeys;

    @BeforeEach
    void setUp() {
        batch.setDistributorId(2L);
        batch.setStatus(BatchStatus.RECEIVED_BY_DISTRIBUTOR);
        when(batches.findById(1L)).thenReturn(Optional.of(batch));
        when(distributor.getId()).thenReturn(2L);
        when(distributor.getRole()).thenReturn(Role.DISTRIBUTOR);
        RestClient.Builder builder = RestClient.builder();
        osrm = MockRestServiceServer.bindTo(builder).build();
        journeys = new TransportJourneyService(batches, mock(RecordRepository.class), null, null, null,
                new ObjectMapper(), builder, mock(BatchLockService.class), new VietnamRouteBoundary(),
                "https://routing.example");
    }

    @Test
    void rejectsCrossingBetweenTwoVietnameseRouteVerticesInDefaultMode() {
        respond(DOMESTIC_COORDINATES, true, DIRECT_LINE);
        respond("105.834200,21.027800;108.202200,16.054400;106.629700,10.823100", false, DIRECT_LINE);
        respond("105.834200,21.027800;106.622300,17.468900;106.629700,10.823100", false, DIRECT_LINE);

        var error = assertThrows(IllegalArgumentException.class,
                () -> journeys.plan(1L, domestic(null), distributor));

        assertTrue(error.getMessage().contains("điểm đi qua"));
        verify(batches, never()).save(batch);
        osrm.verify();
    }

    @Test
    void retriesAnUnusableDomesticRouteWithAnAutomaticWaypoint() {
        String domestic = "[[108.1,16.15],[108.2022,16.0544],[108.25,15.95]]";
        respond("108.100000,16.150000;108.250000,15.950000", true,
                "[[108.1,16.15],[104.9282,11.5564],[108.25,15.95]]");
        respond("108.100000,16.150000;108.202200,16.054400;108.250000,15.950000", false, domestic);

        var route = new TransportRouteRequest(16.15, 108.1, 15.95, 108.25, Mode.DOMESTIC, null);
        var response = journeys.plan(1L, route, distributor);
        assertEquals(domestic, response.plannedRoute().path("coordinates").toString());
        verify(batches).save(batch);
        osrm.verify();
    }

    @Test
    void sendsAnOptionalDomesticWaypointToOsrm() {
        String points = "[[105.8342,21.0278],[106.0,21.02],[106.16,21.02]]";
        respond("105.834200,21.027800;106.000000,21.020000;106.160000,21.020000", false, points);

        var route = new TransportRouteRequest(21.0278, 105.8342, 21.02, 106.16,
                Mode.DOMESTIC, new Waypoint(21.02, 106.0));
        assertEquals(points, journeys.plan(1L, route, distributor).plannedRoute().path("coordinates").toString());
        verify(batches).save(batch);
        osrm.verify();
    }

    @Test
    void acceptsACompliantAlternativeAfterAnOutOfCountryRoute() {
        String coordinates = "105.834200,21.027800;106.160000,21.020000";
        String validLine = "[[105.8342,21.0278],[106.16,21.02]]";
        String foreignLine = "[[105.8342,21.0278],[104.9282,11.5564],[106.16,21.02]]";
        String url = "https://routing.example/route/v1/driving/" + coordinates
                + "?overview=full&geometries=geojson&alternatives=3";
        String response = """
                {"code":"Ok","routes":[
                    {"geometry":{"type":"LineString","coordinates":%s}},
                    {"geometry":{"type":"LineString","coordinates":%s}}
                ]}
                """.formatted(foreignLine, validLine);
        osrm.expect(requestTo(url)).andRespond(withSuccess(response, MediaType.APPLICATION_JSON));

        var route = new TransportRouteRequest(21.0278, 105.8342, 21.02, 106.16, Mode.DOMESTIC, null);
        assertEquals(validLine, journeys.plan(1L, route, distributor).plannedRoute().path("coordinates").toString());
        verify(batches).save(batch);
        osrm.verify();
    }

    @Test
    void allowsForeignOriginOnlyInImportModeAndRequiresVietnameseDestination() {
        var foreignOrigin = new TransportRouteRequest(11.5564, 104.9282, 10.8231, 106.6297, null, null);
        assertThrows(IllegalArgumentException.class, () -> journeys.plan(1L, foreignOrigin, distributor));
        var foreignDestination = new TransportRouteRequest(21.0278, 105.8342, 11.5564, 104.9282, Mode.IMPORT, null);
        assertThrows(IllegalArgumentException.class, () -> journeys.plan(1L, foreignDestination, distributor));
        assertThrows(IllegalArgumentException.class, () -> journeys.plan(1L, domestic(Mode.IMPORT), distributor));

        respond(IMPORT_COORDINATES, false, "[[104.9282,11.5564],[106.6297,10.8231]]");
        var importing = new TransportRouteRequest(11.5564, 104.9282, 10.8231, 106.6297, Mode.IMPORT, null);
        assertEquals("LineString", journeys.plan(1L, importing, distributor).plannedRoute().path("type").asText());
        verify(batches).save(batch);
        osrm.verify();
    }

    private TransportRouteRequest domestic(Mode mode) {
        return new TransportRouteRequest(21.0278, 105.8342, 10.8231, 106.6297, mode, null);
    }

    private void respond(String coordinates, boolean alternatives, String positions) {
        String url = "https://routing.example/route/v1/driving/" + coordinates
                + "?overview=full&geometries=geojson" + (alternatives ? "&alternatives=3" : "");
        String response = """
                {"code":"Ok","routes":[{"geometry":{"type":"LineString","coordinates":%s}}]}
                """.formatted(positions);
        osrm.expect(requestTo(url)).andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
    }
}
