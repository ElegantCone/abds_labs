CREATE TABLE IF NOT EXISTS fact_gauge_bindings ON CLUSTER energosbyt
(
    gauge_id   UInt64,
    realty_id  UInt64,
    created_at DateTime,
    sign       Int8,
    version    UInt64
)
ENGINE = ReplicatedVersionedCollapsingMergeTree('/clickhouse/tables/{shard}/fact_gauge_bindings', '{replica}', sign, version)
ORDER BY (realty_id, gauge_id);

CREATE TABLE IF NOT EXISTS fact_gauge_bindings_dist ON CLUSTER energosbyt AS fact_gauge_bindings
ENGINE = Distributed('energosbyt', currentDatabase(), 'fact_gauge_bindings', (realty_id - 1) % 3);
