CREATE TABLE transport_firestore_sync (
    batch_id bigint NOT NULL REFERENCES batches(id) ON DELETE CASCADE,
    vehicle_id bigint NOT NULL REFERENCES vehicles(id) ON DELETE CASCADE,
    sequence bigint NOT NULL CHECK (sequence > 0),
    record_key varchar(255) NOT NULL,
    received_at timestamptz NOT NULL,
    next_attempt_at timestamptz NOT NULL,
    PRIMARY KEY (batch_id, vehicle_id)
);

CREATE INDEX ix_transport_firestore_sync_pending
    ON transport_firestore_sync (next_attempt_at);