ch() (
    if [ "$#" -ne 2 ]; then
        echo 'Использование: ch <сервис ClickHouse> <SQL-запрос>' >&2
        return 2
    fi

    . ./.env.local || return 1
    docker compose --env-file .env.local exec -T "$1" clickhouse-client \
        --user "$CLICKHOUSE_USER" --password "$CLICKHOUSE_PASSWORD" --query "$2"
)

send_reading() (
    if [ "$#" -ne 2 ]; then
        echo 'Использование: send_reading <day_kw> "YYYY-MM-DD HH:MM:SS"' >&2
        return 2
    fi

    . ./.env.local || return 1
    docker compose --env-file .env.local exec -T -e KAFKA_HEAP_OPTS="-Xms32m -Xmx128m" \
        energosbyt_kafka kafka-console-producer --bootstrap-server "localhost:$KAFKA_INTERNAL_PORT" \
        --topic gauges_shard1 <<EOF
{"realty_id":1,"user_id":1,"tariff_id":1,"gauge_id":1,"reading_date":"2026-10-01","day_kw":$1,"night_kw":300,"created_at":"$2"}
EOF
)
