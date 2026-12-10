CREATE TABLE IF NOT EXISTS dim_tariffs ON CLUSTER energosbyt
(
    id               UInt64,
    name             String,
    price_day_kwph   UInt32,
    price_night_kwph UInt32,
    valid_from       DateTime,
    valid_to         DateTime,
    created_at       DateTime,
    updated_at       DateTime
)
ENGINE = ReplicatedReplacingMergeTree('/clickhouse/tables/{shard}/dim_tariffs', '{replica}', updated_at)
ORDER BY (id, valid_from);

CREATE TABLE IF NOT EXISTS dim_tariffs_dist ON CLUSTER energosbyt AS dim_tariffs
ENGINE = Distributed('energosbyt', currentDatabase(), 'dim_tariffs', (id - 1) % 3);
