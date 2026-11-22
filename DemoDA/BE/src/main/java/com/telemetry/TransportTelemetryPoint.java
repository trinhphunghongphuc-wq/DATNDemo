package com.telemetry;

import java.time.Instant;

public record TransportTelemetryPoint(
        long batchId,
        long vehicleId,
        long sequence,
        String recordKey,
        Instant receivedAt
) {}
