CREATE TABLE IF NOT EXISTS dim_gauges ON CLUSTER energosbyt
(
    id         UInt64,
    name       String,
    country    String,
    created_at DateTime
)
ENGINE = ReplicatedMergeTree('/clickhouse/tables/{shard}/dim_gauges', '{replica}')
ORDER BY (name, id);

CREATE TABLE IF NOT EXISTS dim_gauges_dist ON CLUSTER energosbyt AS dim_gauges
ENGINE = Distributed('energosbyt', currentDatabase(), 'dim_gauges', (id - 1) % 3);
