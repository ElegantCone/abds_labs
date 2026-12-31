from contextlib import closing
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import clickhouse_connect
from airflow.exceptions import AirflowException
from airflow.sdk import Connection, dag, get_current_context, task

MOSCOW = ZoneInfo("Europe/Moscow")
INSERT_SETTINGS = {"distributed_foreground_insert": 1, "insert_quorum": 2}

ORPHANS = """
    FROM fact_payments_dist AS p
    GLOBAL LEFT ANTI JOIN fact_invoice_dist AS i
        ON i.realty_id = p.realty_id AND i.deadline = p.invoice_deadline
    WHERE toStartOfMonth(subtractMonths(p.invoice_deadline, 1)) = %(month)s
"""


def clickhouse():
    conn = Connection.get("energosbyt_ch")
    client = clickhouse_connect.get_client(
        host=conn.host,
        port=conn.port,
        username=conn.login,
        password=conn.password or "",
        database=conn.schema,
    )
    return closing(client)


@dag(
    dag_id="energosbyt_billing",
    schedule="0 3 11 * *",
    start_date=datetime(2023, 11, 1, tzinfo=MOSCOW),
    catchup=False,
    max_active_runs=1,
    default_args={"retries": 2, "retry_delay": timedelta(seconds=15)},
)
def energosbyt_billing():
    @task
    def refresh_billing_month() -> str:
        start = get_current_context()["data_interval_start"].astimezone(MOSCOW)
        month = start.strftime("%Y-%m-01")
        with clickhouse() as client:
            client.command(
                f"ALTER TABLE mart_billing ON CLUSTER energosbyt DROP PARTITION {start:%Y%m}",
                settings={"alter_sync": 2},
            )
            # Сначала складываем частичные оплаты, чтобы JOIN не размножал счета.
            client.command(
                """
                INSERT INTO mart_billing_dist
                SELECT toDate(%(month)s), i.realty_id, r.address,
                       sum(i.price) AS charged, sum(p.amount) AS paid,
                       toInt64(charged) - toInt64(paid) AS debt
                FROM fact_invoice_dist AS i
                GLOBAL LEFT JOIN (
                    SELECT realty_id, invoice_deadline, sum(price) AS amount
                    FROM fact_payments_dist
                    WHERE toStartOfMonth(subtractMonths(invoice_deadline, 1)) = %(month)s
                    GROUP BY realty_id, invoice_deadline
                ) AS p ON i.realty_id = p.realty_id AND i.deadline = p.invoice_deadline
                GLOBAL LEFT JOIN dim_realty_dist AS r ON i.realty_id = r.id
                WHERE toStartOfMonth(subtractMonths(i.deadline, 1)) = %(month)s
                GROUP BY i.realty_id, r.address
                """,
                parameters={"month": month},
                settings=INSERT_SETTINGS,
            )
        return month

    @task(multiple_outputs=False)
    def validate_billing(month: str) -> dict:
        params = {"month": month}
        with clickhouse() as client:
            invoices, expected = client.query(
                """
                SELECT count(), sum(price) FROM fact_invoice_dist
                WHERE toStartOfMonth(subtractMonths(deadline, 1)) = %(month)s
                """,
                parameters=params,
            ).first_row
            rows, charged, paid = client.query(
                """
                SELECT count(), sum(charged), sum(paid) FROM mart_billing_dist
                WHERE billing_month = %(month)s
                """,
                parameters=params,
            ).first_row
            if (rows, charged) != (invoices, expected):
                raise AirflowException(
                    f"{month}: строк витрины {rows}, счетов {invoices}, "
                    f"начислено {charged}, сумма счетов {expected}"
                )
            orphans = client.query("SELECT count() " + ORPHANS, parameters=params).first_row[0]
        return {"month": month, "charged": charged, "paid": paid, "orphans": orphans}

    @task.branch
    def pick_path(report: dict) -> str:
        selected = "quarantine" if report["orphans"] else "publish"
        get_current_context()["ti"].xcom_push(key="selected", value=selected)
        return selected

    @task(multiple_outputs=False)
    def quarantine() -> dict:
        report = get_current_context()["ti"].xcom_pull(task_ids="validate_billing")
        with clickhouse() as client:
            client.command(
                """
                INSERT INTO bad_payments_dist
                SELECT p.realty_id, p.user_id, p.price, p.invoice_deadline, p.created_at, now()
                """ + ORPHANS,
                parameters={"month": report["month"]},
                settings=INSERT_SETTINGS,
            )
        return report

    @task(multiple_outputs=False)
    def publish() -> dict:
        report = get_current_context()["ti"].xcom_pull(task_ids="validate_billing")
        print(f"Витрина месяца {report['month']} опубликована")
        return report

    @task(trigger_rule="none_failed_min_one_success")
    def summary():
        ti = get_current_context()["ti"]
        selected = ti.xcom_pull(task_ids="pick_path", key="selected")
        report = ti.xcom_pull(task_ids=selected)
        print(
            f"Месяц {report['month']}, начислено {report['charged']} коп., "
            f"собрано {report['paid']} коп., платежей-сирот {report['orphans']}"
        )

    branch = pick_path(validate_billing(refresh_billing_month()))
    published = publish()
    quarantined = quarantine()
    branch >> [published, quarantined] >> summary()


energosbyt_billing()
