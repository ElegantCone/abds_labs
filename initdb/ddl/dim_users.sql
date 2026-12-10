CREATE TABLE IF NOT EXISTS dim_users ON CLUSTER energosbyt
(
    id         UInt64,
    fio        String,
    phone      String,
    phone_prev String,
    created_at DateTime,
    updated_at DateTime
)
ENGINE = ReplicatedReplacingMergeTree('/clickhouse/tables/{shard}/dim_users', '{replica}', updated_at)
ORDER BY id;

CREATE TABLE IF NOT EXISTS dim_users_dist ON CLUSTER energosbyt AS dim_users
ENGINE = Distributed('energosbyt', currentDatabase(), 'dim_users', (id - 1) % 3);
