#!/bin/sh
set -eu

env_file=${ENV_FILE:-./.env.local}
set -a
. "$env_file"
set +a

tables='dim_users dim_realty dim_gauges dim_tariffs fact_gauge_bindings fact_invoice'
nodes='energosbyt_ch1 energosbyt_ch2 energosbyt_ch3 energosbyt_ch4 energosbyt_ch5 energosbyt_ch6'
topics='gauges_shard1 payments_shard1
        gauges_shard2 payments_shard2
        gauges_shard3 payments_shard3'
demo_payment="realty_id = 1000001 AND user_id = 1000001 AND price = 12345
    AND invoice_deadline = '2023-12-10' AND created_at = '2023-12-09 12:00:00'"

compose() {
    docker compose --env-file "$env_file" "$@"
}

ch() {
    service=$1
    database=$2
    shift 2
    compose exec -T "$service" clickhouse-client --user "$CLICKHOUSE_USER" \
        --password "$CLICKHOUSE_PASSWORD" --database "$database" "$@"
}

kafka() {
    tool=$1
    shift
    compose exec -T -e KAFKA_HEAP_OPTS="-Xms32m -Xmx128m" energosbyt_kafka "$tool" \
        --bootstrap-server "localhost:$KAFKA_INTERNAL_PORT" "$@"
}

keeper() {
    compose exec -T energosbyt_keeper1 clickhouse-keeper-client "$@"
}

wait_for() {
    attempts=0
    until "$@"; do
        attempts=$((attempts + 1))
        if [ "$attempts" -ge 60 ]; then
            echo "Timed out: $*" >&2
            return 1
        fi
        sleep 2
    done
}

cluster_ready() {
    [ "$(ch energosbyt_ch1 default --query "
        SELECT uniqExact(hostName()) FROM clusterAllReplicas('energosbyt', system.one)
    " 2>/dev/null)" = 6 ] &&
        ch energosbyt_ch1 default --receive_timeout=5 \
            --query "SELECT count() FROM system.zookeeper WHERE path = '/'" >/dev/null 2>&1
}

topic_count_is() {
    listed_topics=$(kafka kafka-topics --list) || return
    printf '%s\n' "$listed_topics" |
        awk -v expected="$1" '/^(gauges|payments)_shard[123]$/ { count++ } END { exit count != expected }'
}

remove_keeper_paths() {
    keeper_check=$(keeper --query 'exists /clickhouse') || return
    if [ "$keeper_check" = 1 ]; then
        printf 'rmr /clickhouse 100000\ny\n' | keeper || return
    fi
    [ "$(keeper --query 'exists /clickhouse')" = 0 ] || return 1
    echo "Keeper чист."
}

case ${1:-} in
    volumes)
        umask 000
        mkdir -p "$LAB2_VOLUME_DIR/kafka" "$LAB2_VOLUME_DIR/grafana" "$LAB2_VOLUME_DIR/prometheus"
        mkdir -p "$LAB2_VOLUME_DIR/airflow-logs"
        ;;
    airflow-wait)
        wait_for curl -fs --max-time 3 "http://localhost:$AIRFLOW_PORT/healthz" -o /dev/null
        echo "Airflow готов: http://localhost:$AIRFLOW_PORT"
        ;;
    schema)
        echo "Создаём таблицы на кластере..."
        wait_for cluster_ready
        ch energosbyt_ch1 default --query "CREATE DATABASE IF NOT EXISTS \`$CLICKHOUSE_DATABASE\` ON CLUSTER energosbyt"
        set -- $tables fact_meter_readings fact_payments mart_billing bad_payments
        for table in "$@"; do
            sql_file="initdb/ddl/$table.sql"
            echo "==> Выполняю: $sql_file"
            ch energosbyt_ch1 "$CLICKHOUSE_DATABASE" --multiquery < "$sql_file"
        done
        echo "Готово: успешно выполнено скриптов: $# из $#"
        ;;
    kafka-schema)
        echo "Создаём Kafka интеграцию..."
        for topic in $topics; do
            wait_for kafka kafka-topics --create --if-not-exists --topic "$topic" \
                --partitions 1 --replication-factor 1
        done
        wait_for topic_count_is 6
        set -- 1 2 3
        sql_file=initdb/ddl/kafka.sql
        for shard in "$@"; do
            echo "==> Выполняю: $sql_file"
            sed -e "s/@SHARD@/$shard/g" -e "s/@KAFKA_PORT@/$KAFKA_INTERNAL_PORT/g" "$sql_file" |
                ch "energosbyt_ch$((2 * shard - 1))" "$CLICKHOUSE_DATABASE" --multiquery
        done
        echo "Готово: успешно выполнено скриптов: $# из $#"
        ;;
    load)
        data_dir=${DATA_DIR:-data}
        # Check all inputs before the first insert to avoid a partial load on invalid input.
        for table in $tables; do
            if [ ! -s "$data_dir/$table.csv" ]; then
                echo "Missing dataset: $data_dir/$table.csv (run make gen)" >&2
                exit 1
            fi
            rows=$(ch energosbyt_ch1 "$CLICKHOUSE_DATABASE" --query "SELECT count() FROM ${table}_dist")
            if [ "$rows" != 0 ]; then
                echo "Table ${table}_dist already contains rows (run make teardown and make setup to reload)" >&2
                exit 1
            fi
        done
        for table in $tables; do
            echo "Загружаем $table..."
            ch energosbyt_ch1 "$CLICKHOUSE_DATABASE" --distributed_foreground_insert=1 --insert_quorum=2 \
                --query "INSERT INTO ${table}_dist FORMAT CSVWithNames" < "$data_dir/$table.csv"
        done
        ;;
    demo-orphan)
        ch energosbyt_ch1 "$CLICKHOUSE_DATABASE" --distributed_foreground_insert=1 \
            --insert_quorum=2 --insert_deduplicate=0 --query "
            INSERT INTO fact_payments_dist
            SELECT 1000001, 1000001, 12345, toDate('2023-12-10'), toDateTime('2023-12-09 12:00:00')
            WHERE NOT EXISTS (SELECT 1 FROM fact_payments_dist WHERE $demo_payment)"
        ;;
    demo-fix)
        ch energosbyt_ch1 "$CLICKHOUSE_DATABASE" --mutations_sync=2 --query "
            ALTER TABLE fact_payments ON CLUSTER energosbyt
            DELETE IN PARTITION 202312 WHERE $demo_payment"
        ;;
    teardown)
        echo "Удаляем таблицы на кластере..."
        ch energosbyt_ch1 default --query "DROP DATABASE IF EXISTS \`$CLICKHOUSE_DATABASE\` ON CLUSTER energosbyt SYNC"
        echo "Сбрасываем очередь Kafka (шесть топиков и группы потребителей)..."
        groups=$(kafka kafka-consumer-groups --list)
        for topic in $topics; do
            group="clickhouse_$topic"
            if printf '%s\n' "$groups" | grep -Fxq "$group"; then
                wait_for kafka kafka-consumer-groups --delete --group "$group"
            fi
            kafka kafka-topics --delete --if-exists --topic "$topic"
        done
        wait_for topic_count_is 0
        # Stop the DDL workers so they cannot recreate Keeper paths during cleanup.
        compose stop $nodes
        echo "Чистим дерево таблиц в Keeper..."
        keeper_status=0
        remove_keeper_paths || keeper_status=$?
        compose start $nodes
        [ "$keeper_status" -eq 0 ] || exit 1
        wait_for cluster_ready
        ;;
    *)
        echo "Usage: $0 volumes|schema|kafka-schema|load|airflow-wait|demo-orphan|demo-fix|teardown" >&2
        exit 2
        ;;
esac
