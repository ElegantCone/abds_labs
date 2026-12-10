CREATE TABLE IF NOT EXISTS fact_invoice ON CLUSTER energosbyt
(
    realty_id UInt64,
    user_id   UInt64,
    tariff_id UInt64,
    gauge_id  UInt64,
    day_kw     UInt32,
    night_kw   UInt32,
    price      UInt64,
    deadline   Date,
    created_at DateTime
)
ENGINE = ReplicatedMergeTree('/clickhouse/tables/{shard}/fact_invoice', '{replica}')
PARTITION BY toYYYYMM(created_at)
ORDER BY (realty_id, deadline);

CREATE TABLE IF NOT EXISTS fact_invoice_dist ON CLUSTER energosbyt AS fact_invoice
ENGINE = Distributed('energosbyt', currentDatabase(), 'fact_invoice', (realty_id - 1) % 3);
