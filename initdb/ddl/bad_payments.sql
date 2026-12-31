CREATE TABLE IF NOT EXISTS bad_payments ON CLUSTER energosbyt
(
    realty_id        UInt64,
    user_id          UInt64,
    price            UInt64,
    invoice_deadline Date,
    created_at       DateTime,
    quarantined_at   DateTime
)
ENGINE = ReplicatedMergeTree('/clickhouse/tables/{shard}/bad_payments', '{replica}')
PARTITION BY toYYYYMM(invoice_deadline)
ORDER BY (invoice_deadline, realty_id, created_at);

CREATE TABLE IF NOT EXISTS bad_payments_dist ON CLUSTER energosbyt AS bad_payments
ENGINE = Distributed('energosbyt', currentDatabase(), 'bad_payments', (realty_id - 1) % 3);
