CREATE TABLE IF NOT EXISTS mart_billing ON CLUSTER energosbyt
(
    billing_month Date,
    realty_id     UInt64,
    address       String,
    charged       UInt64,
    paid          UInt64,
    debt          Int64
)
ENGINE = ReplicatedMergeTree('/clickhouse/tables/{shard}/mart_billing', '{replica}')
PARTITION BY toYYYYMM(billing_month)
ORDER BY (billing_month, realty_id);

CREATE TABLE IF NOT EXISTS mart_billing_dist ON CLUSTER energosbyt AS mart_billing
ENGINE = Distributed('energosbyt', currentDatabase(), 'mart_billing', (realty_id - 1) % 3);
