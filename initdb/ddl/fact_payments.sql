CREATE TABLE IF NOT EXISTS fact_payments ON CLUSTER energosbyt
(
    realty_id        UInt64,
    user_id          UInt64,
    price            UInt64,
    invoice_deadline Date,
    created_at       DateTime
)
ENGINE = ReplicatedMergeTree('/clickhouse/tables/{shard}/fact_payments', '{replica}')
PARTITION BY toYYYYMM(created_at)
ORDER BY (realty_id, created_at, invoice_deadline);

CREATE TABLE IF NOT EXISTS fact_payments_dist ON CLUSTER energosbyt AS fact_payments
ENGINE = Distributed('energosbyt', currentDatabase(), 'fact_payments', (realty_id - 1) % 3);
