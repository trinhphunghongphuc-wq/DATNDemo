package com.telemetry;

import com.google.api.core.ApiFuture;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
@ConditionalOnProperty(name = "app.firestore.enabled", havingValue = "true")
@DependsOnDatabaseInitialization
public class FirestoreTransportTelemetry {
    private static final Logger log = LoggerFactory.getLogger(FirestoreTransportTelemetry.class);

    private final JdbcTemplate jdbc;
    private final Firestore db;
    private final CollectionReference points;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
            task -> new Thread(task, "firestore-transport-sync"));

    public FirestoreTransportTelemetry(
            JdbcTemplate jdbc,
            @Value("${app.firestore.project-id}") String projectId,
            @Value("${app.firestore.namespace}") String namespace
    ) {
        if (projectId.isBlank()) {
            throw new IllegalArgumentException("FIRESTORE_PROJECT_ID is required when Firestore is enabled");
        }
        if (!namespace.matches("[A-Za-z0-9_-]{1,40}")) {
            throw new IllegalArgumentException("FIRESTORE_NAMESPACE must have 1–40 letters, digits, _ or -");
        }

        this.jdbc = jdbc;
        this.db = FirestoreOptions.getDefaultInstance().toBuilder()
                .setProjectId(projectId)
                .build()
                .getService();
        this.points = db.collection("chaintrack_telemetry_" + namespace);
    }

    // The pending update commits with the transport record.
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void queue(TransportTelemetryPoint point) {
        jdbc.update("""
                INSERT INTO transport_firestore_sync
                    (batch_id, vehicle_id, sequence, record_key, received_at, next_attempt_at)
                VALUES (?, ?, ?, ?, ?, CURRENT_TIMESTAMP)
                ON CONFLICT (batch_id, vehicle_id) DO UPDATE SET
                    sequence = EXCLUDED.sequence,
                    record_key = EXCLUDED.record_key,
                    received_at = EXCLUDED.received_at,
                    next_attempt_at = EXCLUDED.next_attempt_at
                WHERE transport_firestore_sync.sequence < EXCLUDED.sequence
                """, point.batchId(), point.vehicleId(), point.sequence(), point.recordKey(),
                OffsetDateTime.ofInstant(point.receivedAt(), ZoneOffset.UTC));
    }

    public List<TransportTelemetryPoint> findByBatch(long batchId) {
        return await(points.whereEqualTo("batchId", batchId).get())
                .getDocuments()
                .stream()
                .map(row -> {
                    Timestamp receivedAt = row.getTimestamp("receivedAt");
                    return new TransportTelemetryPoint(
                            batchId, row.getLong("vehicleId"), row.getLong("sequence"),
                            row.getString("recordKey"),
                            Instant.ofEpochSecond(receivedAt.getSeconds(), receivedAt.getNanos()));
                })
                .sorted(Comparator.comparingLong(TransportTelemetryPoint::vehicleId))
                .toList();
    }

    @PostConstruct
    void start() {
        worker.scheduleWithFixedDelay(this::syncPending, 0, 5, TimeUnit.SECONDS);
    }

    @PreDestroy
    void stop() throws Exception {
        worker.shutdownNow();
        db.close();
    }

    private void syncPending() {
        try {
            var pending = jdbc.query("""
                    SELECT batch_id, vehicle_id, sequence, record_key, received_at
                    FROM transport_firestore_sync
                    WHERE next_attempt_at <= CURRENT_TIMESTAMP
                    ORDER BY next_attempt_at, batch_id, vehicle_id
                    LIMIT 10
                    """, (row, index) -> new TransportTelemetryPoint(
                    row.getLong("batch_id"), row.getLong("vehicle_id"), row.getLong("sequence"),
                    row.getString("record_key"),
                    row.getObject("received_at", OffsetDateTime.class).toInstant()));

            for (var point : pending) {
                if (Thread.currentThread().isInterrupted()) return;
                sync(point);
            }
        } catch (RuntimeException ex) {
            log.error("Could not process pending Firestore telemetry", ex);
        }
    }

    private void sync(TransportTelemetryPoint point) {
        try {
            var document = points.document(point.batchId() + "_" + point.vehicleId());
            await(db.runTransaction(tx -> {
                Long currentSequence = tx.get(document).get().getLong("sequence");
                if (currentSequence == null || currentSequence < point.sequence()) {
                    tx.set(document, Map.of(
                            "batchId", point.batchId(),
                            "vehicleId", point.vehicleId(),
                            "sequence", point.sequence(),
                            "recordKey", point.recordKey(),
                            "receivedAt", Timestamp.ofTimeSecondsAndNanos(
                                    point.receivedAt().getEpochSecond(), point.receivedAt().getNano())
                    ));
                }
                return null;
            }));
            // A newer point can replace this entry while the network request is running.
            jdbc.update("""
                    DELETE FROM transport_firestore_sync
                    WHERE batch_id = ? AND vehicle_id = ? AND sequence = ?
                    """, point.batchId(), point.vehicleId(), point.sequence());
        } catch (CloudAccessException ex) {
            if (Thread.currentThread().isInterrupted()) return;
            log.warn("Firestore telemetry sync failed for batch {} vehicle {}: {}",
                    point.batchId(), point.vehicleId(), ex.getCause().toString());
            jdbc.update("""
                    UPDATE transport_firestore_sync
                    SET next_attempt_at = CURRENT_TIMESTAMP + INTERVAL '30 seconds'
                    WHERE batch_id = ? AND vehicle_id = ? AND sequence = ?
                    """, point.batchId(), point.vehicleId(), point.sequence());
        }
    }

    private static <T> T await(ApiFuture<T> future) {
        try {
            return future.get(5, TimeUnit.SECONDS);
        } catch (TimeoutException ex) {
            future.cancel(true);
            throw new CloudAccessException(ex);
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new CloudAccessException(ex);
        } catch (ExecutionException ex) {
            throw new CloudAccessException(ex.getCause());
        }
    }

    public static final class CloudAccessException extends RuntimeException {
        private CloudAccessException(Throwable cause) {
            super(cause);
        }
    }
}
