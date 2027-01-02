FROM apache/airflow:3.1.0

RUN pip install --no-cache-dir clickhouse-connect==0.8.8
COPY start.sh render_config.py /opt/airflow/
CMD ["bash", "/opt/airflow/start.sh"]
