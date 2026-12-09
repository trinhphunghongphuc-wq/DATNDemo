package com.controller;

import com.exception.ResourceNotFoundException;
import com.repository.BatchRepository;
import com.security.CustomUserDetails;
import com.telemetry.FirestoreTransportTelemetry;
import com.telemetry.TransportTelemetryPoint;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/distributor/batches/{batchId}/firestore-telemetry")
@PreAuthorize("hasRole('DISTRIBUTOR')")
@RequiredArgsConstructor
public class TransportFirestoreController {
    private final BatchRepository batches;
    private final ObjectProvider<FirestoreTransportTelemetry> telemetry;

    @GetMapping
    public ResponseEntity<TelemetryResponse> latest(
            @PathVariable Long batchId, @AuthenticationPrincipal CustomUserDetails user
    ) {
        batches.findByIdAndDistributorId(batchId, user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy lô hàng."));

        var service = telemetry.getIfAvailable();
        if (service == null) {
            return ResponseEntity.ok(new TelemetryResponse(false, List.of()));
        }
        try {
            return ResponseEntity.ok(new TelemetryResponse(true, service.findByBatch(batchId)));
        } catch (FirestoreTransportTelemetry.CloudAccessException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
    }

    public record TelemetryResponse(boolean enabled, List<TransportTelemetryPoint> vehicles) {}
}
