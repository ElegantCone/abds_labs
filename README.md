# Лабораторный проект

[![labs](https://github.com/ElegantCone/abds_labs/actions/workflows/energosbyt.lab.yml/badge.svg)](https://github.com/ElegantCone/abds_labs/actions/workflows/energosbyt.lab.yml)

Backend-сервис вымышленной ЖКХ-компании для практики по курсу «Архитектура систем обработки больших данных».

- [Лабораторная 1](#лабораторная-1)
- [Лабораторная 2](#лабораторная-2) 

## Лабораторная 1

### Запуск проекта

Проект запускается с помощью Makefile и следующей последовательности команд:

```sh
make run
make setup
curl http://localhost:8080/ping
make teardown
make stop
```

| Команда         | Действие                                                                       |
|-----------------|--------------------------------------------------------------------------------|
| `make run`      | Собрать и поднять сервисы                                                      |
| `make stop`     | Остановить и удалить контейнеры, сохранить локальные данные ClickHouse         |
| `make gen`      | Создать CSV в `data/` отдельным запуском генератора в Docker                   |
| `make load`     | Проверить наличие CSV, удалить таблицы датасета, создать схему и загрузить CSV |
| `make setup`    | Последовательно выполнить `gen`, затем `load`; нужен запущенный ClickHouse     |
| `make teardown` | Удалить таблицы; базу оставить                                                 |

**`make load` и `make setup` заменяют содержимое таблиц данными из CSV.**
Повторная загрузка не создаёт дублей, поскольку перед импортом таблицы пересоздаются

### Конфигурация

Все параметры хранятся в `.env.local`:

- `APP_PORT` - порт приложения.
- `CLICKHOUSE_*` - специфичные настройки clickhouse.

Для запуска нужны Java 26 и переменные из `.env.local` в окружении процесса.

### HTTP API

Сервис работает без авторизации.
Коллекция для ручного запуска: [`api/postman_collection.json`](api/postman_collection.json).

| Запрос                                                              | Результат                                              |
|---------------------------------------------------------------------|--------------------------------------------------------|
| `GET /ping`                                                         | `200`, пустое тело                                     |
| `GET /users/{id}`                                                   | Объект; отсутствующий собственник — `404`              |
| `PATCH /users/{id}`                                                 | Изменение данных собственника; `204` без тела          |
| `GET /realty/{id}`                                                  | Объект отсутствующее здание — `404`                    |
| `POST /realty/{id}/readings`                                        | Добавление показания или корректировки; `201` без тела |
| `GET /realty/{id}/readings?date_from=2026-10-01&date_to=2026-10-31` | Актуальные показания и количество строк                |
| `GET /realty/{id}/invoices?limit=10&offset=0`                       | Страница счетов и общее количество счетов объекта      |
| `GET /tariffs?date=2026-10-27`                                      | Действующая версия тарифа с наименьшим подходящим `id` |
| `POST /realty/{id}/gauges`                                          | Установка или замена счётчика; `201` без тела          |

#### Изменение собственника

Хотя бы одно из полей `fio` и `phone` обязательно.
`fio` не может состоять из пробелов, не должно быть явным null.
Телефон содержит `+` и 7–15 цифр, первая цифра ненулевая.
При отсутствии обоих полей возвращается `400`.

ФИО обновляется через SCD 1. При смене телефона прежнее значение
переходит в `phone_prev` (SCD 3); повтор того же номера не меняет `phone_prev`.

#### Показания

Обязательны `user_id`, `gauge_id`, `tariff_id`, `reading_date`, `day_kw`, `night_kw`.
Числа передаются JSON-числами без дробной части. `day_kw` и `night_kw` находятся
в диапазоне UInt32. Дата имеет формат `YYYY-MM-DD`

Корректировка выполняется новым INSERT с тем же ключом

Если за дату есть разные счётчики, выбирается самое позднее `created_at`,
затем больший `gauge_id`.
Порядок дат в ответе - по возрастанию

#### Счета и тарифы

`limit` и `offset` — неотрицательные целые числа, по умолчанию `10` и `0`.
Ответ содержит счета с указанными ограничениями и общее количество счетов без учета ограничений:
`{"invoices":[...],"count":N}`.
Сортировка — по убыванию `created_at`; при одинаковом времени используются
дополнительные поля для стабильной пагинации. `limit=0` возвращает пустую страницу.

#### Установка счётчика

Тело: `{"gauge_id":2}`. Поле обязательно, должно быть неотрицательным целым числом.
При замене одним INSERT записываются копия старой строки с противоположным знаком и прежней версией, а также новая
установка с `sign=1`, `version=v+1`. Если активной установки нет, версия равна `1`.

### Схема ClickHouse

DDL находится в [`initdb/ddl`](initdb/ddl). Для таблиц выбраны следующие ключи сортировки и партиционирование:

| Таблица               | `ORDER BY`                            | Партиционирование и обоснование                                                      |
|-----------------------|---------------------------------------|--------------------------------------------------------------------------------------|
| `dim_realty`          | `(address, id)`                       | Нет: небольшой справочник; адрес группирует объекты одного дома                      |
| `dim_gauges`          | `(name, id)`                          | Нет: небольшой справочник; группировка по модели, id различает счётчики              |
| `dim_tariffs`         | `(id, valid_from)`                    | Нет: сохраняются разные интервальные версии одного тарифа                            |
| `dim_users`           | `id`                                  | Нет: одна актуальная строка собственника                                             |
| `fact_gauge_bindings` | `(gauge_id, realty_id)`               | Нет: установка и аннулирование одной версии могут схлопнуться                        |
| `fact_meter_readings` | `(realty_id, gauge_id, reading_date)` | `toYYYYMM(reading_date)`: месячные периоды и корректировки остаются в одной партиции |
| `fact_invoice`        | `(realty_id, created_at, gauge_id)`   | `toYYYYMM(created_at)`: чтение счетов объекта по времени и обслуживание по месяцам   |

### Генерация данных

`make gen` создаёт 7 CSV с заголовками в `data/` (папка исключена из git).
Для запуска нужны Java 26, указанная в Gradle toolchain, и `make`; Gradle запускается через Wrapper.
Seed равен 42.

Генератор создаёт 1000 помещений в 4 домах и по 1 собственнику
на помещение, 1100 счётчиков (включая 100 замен у случайно выбранных объектов),
1200 строк привязок, 3 тарифа с 7 версиями каждого и 36000 счетов.
Показания покрывают каждый день с 2023-11-01 по 2026-10-31;
около 3% дат имеют дополнительную корректировку с более поздним `created_at`.

Площади, ФИО, телефоны, модели счётчиков и даты записей различаются.
Потребление учитывает индивидуальный профиль помещения, сезонность и выходные.
Замены происходят 1 числа случайного месяца; накопленные показания нового
счётчика начинаются с 0. Счета выставляются в конце месяца по сумме суточного
расхода и действующей версии тарифа, срок оплаты — 10-е число следующего месяца.

### Ручные сценарии SCD

Для проверки работоспособности, были проведены проверки из таблицы ниже. В качестве исходного состояния сервис был запущен со штатным генератором через make

| Сценарий                          | Какой SCD                    | Как проверить                                                     | SQL/HTTP запрос                                                                                                                                                                                                                                                                                                                                                                                             | Результат                                                                                                                                                                                                                                                                                                                                                                                           |
|-----------------------------------|------------------------------|-------------------------------------------------------------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Собственник сменил фамилию        | SCD 1                        | `GET /users/{id}`: ФИО новое, старого значения нет нигде          | `GET /users/1` -> `PATCH /users/{id}` с телом `{"fio": "Камышевский Иван Иванович"}` -> `GET /users/1``                                                                                                                                                                                                                                                                                                     | `{"id": 1,"fio": "Камышевский Иван Иванович","phone": "+79322391959","phone_prev": ""}`                                                                                                                                                                                                                                                                                                             |
| Собственник сменил телефон дважды | SCD 3                        | `GET /users/{id}`: `phone` — последний, `phone_prev` — предыдущий | `GET /users/2` -> `PATCH /users/2` с телом `{"phone": "+79134567898"}` x2 -> `GET /users/2`                                                                                                                                                                                                                                                                                                                 | `{"id": 2,"fio": "Петров Сергей Евгеньевич","phone": "+79134567898","phone_prev": "+79151915548"}` - предыдущий телефон при повторной попытке записи нового остался в phone_prev                                                                                                                                                                                                                    |
| Изменился тариф с 1 ноября        | SCD 2                        | `GET /tariffs?date=` до и после 1 ноября возвращает разные версии | `ALTER TABLE dim_tariffs update valid_to = '2026-11-01 00:00:00' WHERE id = 1 AND price_day_kwph = 750` <br/> `insert into dim_tariffs (id, name, price_day_kwph, price_night_kwph, valid_from, valid_to, created_at, updated_at) values (1, 'День-ночь', 1000, 680, '2026-11-01 00:00:00', '2099-01-01 00:00:00', now(), now())`                                                                           | `GET /tariffs?date='2026-11-01` возвращает `{"id": 1,"name": "День-Ночь","price_day_kwph": 1000,"price_night_kwph": 680,"valid_from": "2026-11-01 00:00:00","valid_to": "2099-01-01 00:00:00"}`<br/> `GET /tariffs?date='2026-11-01` возвращает `{"id": 1,"name": "День–Ночь","price_day_kwph": 750,"price_night_kwph": 450,"valid_from": "2026-07-01 00:00:00","valid_to": "2026-11-01 00:00:00"}` |
| Пересчёт счёта за старый месяц    | SCD 2                        | Старый счёт не меняется, а цена берётся по версии на дату счёта   | `SELECT i.created_at, i.realty_id, i.price AS saved_price,i.day_kw * toUInt64(t.price_day_kwph) + i.night_kw * toUInt64(t.price_night_kwph) AS recalculated_priceFROM fact_invoice AS i INNER JOIN (SELECT * FROM dim_tariffs FINAL) AS t ON i.tariff_id = t.id WHERE i.tariff_id = 1 AND realty_id = 7 AND i.created_at >= t.valid_from AND i.created_at < t.valid_to ORDER BY i.created_at DESC LIMIT 1;` | saved_price аналогична recalculated_price (240750)                                                                                                                                                                                                                                                                                                                                                  |
| Корректировка показания           | ReplacingMergeTree           | `GET /realty/{id}/readings` возвращает одно значение за дату      | `POST /realty/7/readings` -> `select * from fact_meter_readings final where reading_date = '2026-10-02' and user_id = 1 and realty_id = 7`                                                                                                                                                                                                                                                                  | Без final возвращается две физические версии                                                                                                                                                                                                                                                                                                                                                        |
| Замена счётчика                   | VersionedCollapsingMergeTree | `POST /realty/{id}/gauges` аннулирует старую установку            | `POST realty/17/gauges` с телом `{"gauge_id": 17}`                                                                                                                                                                                                                                                                                                                                                          | Сделана новая запись для старого счетчика (-1 со старой версией) и для нового (1 с версией + 1)                                                                                                                                                                                                                                                                                                     |
| Ошибочная строка с лишним нулём   | DELETE                       | Удалите строку через SQL, покажите, что её больше нет             | `alter table fact_invoice delete where price = 227800 and realty_id = 1 and user_id - 573 and tariff_id = 1 and gauge_id = 1` <br/> `select * from fact_invoice where price = 227800 and realty_id = 1 and user_id - 573 and tariff_id = 1 and gauge_id = 1;`                                                                                                                                               |                                                                                                                                                                                                                                                                                                                                                                                                     |

Дополнительные проверки:

| Проверка                                            | Ожидаемый результат                                                                           | Фактический результат                                                                      |
|-----------------------------------------------------|-----------------------------------------------------------------------------------------------|--------------------------------------------------------------------------------------------|
| У тарифа есть две версии с разными `valid_from`     | `SELECT id FROM dim_tariffs FINAL GROUP BY id HAVING count() >= 2` не пуст                    | 3 id: 1, 2, 3                                                                              |
| В `fact_gauge_bindings` есть строка с `version ≥ 2` | есть (после замены счётчика). Считайте с `FINAL`: строки `sign = -1` при слиянии схлопываются | 100 записей по запросу `SELECT count(*) FROM fact_gauge_bindings final where version >= 2` |

## Лабораторная 2

[Коллекция Postman](api/postman_collection_2.json)

[Java-продюсер](src/main/java/org/itmo/backend/streaming/MeterStreamer.java), [DDL приёма по шардам](initdb/ddl/kafka.sql), [таблица платежей](initdb/ddl/fact_payments.sql), [эндпоинт платежей](src/main/java/org/itmo/backend/api/RealtyController.java), [SQL-запросы дашборда](configs/grafana/dashboards/energosbyt.json) и [сценарии подготовки и очистки](initdb/scripts/run_sql.sh)

### Запуск

```bash
make run
make setup
curl -fsS http://localhost:8081/ping
make streamer-start
```

| Адрес                              | Сервис                   |
|------------------------------------|--------------------------|
| `localhost:8081`                   | HTTP API                 |
| `localhost:8080`                   | Kafka UI                 |
| `localhost:8123`, `localhost:9000` | HTTP и native-интерфейсы |
| `localhost:9092`                   | Kafka                    |
| `localhost:9090`                   | Prometheus               |
| `localhost:3000`                   | Grafana                  |

### HTTP API

| Метод и путь                                                        | Результат                                                                   |
|---------------------------------------------------------------------|-----------------------------------------------------------------------------|
| `GET /ping`                                                         | `200` с пустым телом                                                        |
| `GET /users/{id}`                                                   | Собственник                                                                 |
| `GET /realty/{id}`                                                  | Объект                                                                      |
| `GET /tariffs?date=2026-10-01`                                      | Тариф на дату                                                               |
| `GET /realty/{id}/invoices?limit=10&offset=0`                       | Страница счетов и общее количество                                          |
| `GET /realty/{id}/readings?date_from=2026-10-01&date_to=2026-10-31` | Последняя версия показания за каждый день включительно и количество записей |
| `GET /realty/{id}/payments?limit=10&offset=0`                       | Платежи в порядке убывания `created_at` и общее количество платежей         |

Неверные параметры возвращают `400`, отсутствующий объект — `404`. События показаний, включая корректировки, и платежи публикуются в Kafka.

### Ручные проверки

#### Показание легло на свой шард

```bash
send_reading 1250 '2026-10-01 20:01:00'
ch energosbyt_ch1 "
    SELECT hostName() AS host, day_kw
    FROM clusterAllReplicas('energosbyt', energosbyt.fact_meter_readings) FINAL
    WHERE realty_id = 1 AND reading_date = '2026-10-01'
    ORDER BY host
"
```

Объект `1` попал в `gauges_shard1` по правилу `(1 - 1) % 3 + 1 = 1`. После обработки сообщения запрос вернул две строки со значением `1250`, по одной на `ch1` и `ch2`.

#### Репликация внутри шарда

```bash
ch energosbyt_ch1 "
    SELECT hostName() AS host, count() AS readings
    FROM clusterAllReplicas('energosbyt', energosbyt.fact_meter_readings) FINAL
    GROUP BY host
    ORDER BY host
"
```

После полного прогона число показаний совпало на репликах внутри каждого шарда. На `ch1` и `ch2` было по 366064 строки, на `ch3` и `ch4` — по 364968, на `ch5` и `ch6` — по 364968.

#### Корректировка из потока

```bash
send_reading 1260 '2026-10-01 20:02:00'
ch energosbyt_ch1 "
    SELECT reading_date, day_kw, created_at
    FROM energosbyt.fact_meter_readings FINAL
    WHERE realty_id = 1 AND reading_date = '2026-10-01'
"
```

После обработки корректировки запрос вернул одну строку за `2026-10-01` со значением `1260` и `created_at = 2026-10-01 20:02:00`.

#### Сервис лабы 1 работает на кластере

```bash
curl -fsS 'http://localhost:8081/realty/1/readings?date_from=2026-10-01&date_to=2026-10-01'
```

API вернул `count: 1` и одну запись в `readings` за `2026-10-01` со значением `day_kw: 1260`.

#### Отказ второй реплики

```bash
docker compose --env-file .env.local stop energosbyt_ch2
send_reading 1270 '2026-10-01 20:03:00'
ch energosbyt_ch1 "
    SELECT day_kw FROM energosbyt.fact_meter_readings FINAL
    WHERE realty_id = 1 AND reading_date = '2026-10-01'
"
```

Пока `ch2` был остановлен, `ch1` принял новое значение `1270`. Запускаем вторую реплику:

```bash
docker compose --env-file .env.local start energosbyt_ch2
docker compose --env-file .env.local ps energosbyt_ch2
```

Как только `ch2` целиком поднимется, проверяем:

```bash
ch energosbyt_ch2 "SYSTEM SYNC REPLICA energosbyt.fact_meter_readings"
ch energosbyt_ch1 "
    SELECT hostName() AS host, day_kw
    FROM clusterAllReplicas('energosbyt', energosbyt.fact_meter_readings) FINAL
    WHERE realty_id = 1 AND reading_date = '2026-10-01'
    ORDER BY host
"
```

После восстановления обе реплики вернули `1270`.

#### Платежи и собираемость

```bash
ch energosbyt_ch1 "
    SELECT
        (SELECT sum(price) FROM energosbyt.fact_payments_dist) AS paid,
        (SELECT sum(price) FROM energosbyt.fact_invoice_dist) AS charged,
        round(100.0 * paid / nullIf(charged, 0), 2) AS collected_pct
"
```

В полном прогоне оплачено 6_626_713_770 из 7_354_371_495 копеек. Это 90,11% начислений. На панели «Собираемость по месяцам» суммы оплаты ниже начислений. [Дашборд Grafana](http://localhost:3000/d/energosbyt-lab2)

#### Потребление читается со всех шардов

```bash
ch energosbyt_ch1 "
    SELECT _shard_num AS shard, count() AS readings
    FROM cluster('energosbyt', energosbyt.fact_meter_readings)
    GROUP BY shard
    ORDER BY shard
"
ch energosbyt_ch1 "
    SELECT uniqExact(toStartOfMonth(reading_date)) AS months
    FROM energosbyt.fact_meter_readings_dist
"
```

При полном прогоне показания поступили на все три шарда. SQL-запрос и панель «Потребление по месяцам» показали 36 месяцев за период с ноября 2023 года по октябрь 2026 года. [Дашборд Grafana](http://localhost:3000/d/energosbyt-lab2)
