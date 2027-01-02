#!/usr/bin/env bash
set -euo pipefail

airflow db migrate
python render_config.py
airflow connections import --overwrite connections.json

airflow dag-processor &
airflow scheduler &
exec airflow api-server --host 0.0.0.0 --port 8080
