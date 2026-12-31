ENV_FILE ?= .env.local
DATA_DIR ?= $(CURDIR)/data
export ENV_FILE := $(abspath $(ENV_FILE))
export DATA_DIR := $(abspath $(DATA_DIR))
COMPOSE = docker compose --env-file "$(ENV_FILE)"
CLUSTER = ./initdb/scripts/run_sql.sh

.PHONY: run rund stop setup schema kafka-schema gen load teardown streamer-start streamer-stop
.PHONY: airflow-wait demo-orphan demo-fix
.DEFAULT_GOAL := run

run:
	@if [ -n "$$GITHUB_ENV" ]; then \
		printf 'COMPOSE_ENV_FILES=%s\n' "$(ENV_FILE)" >> "$$GITHUB_ENV"; \
	fi
	$(CLUSTER) volumes
	$(COMPOSE) up -d --build

rund:
	$(CLUSTER) volumes
	$(COMPOSE) up --build

stop:
	$(COMPOSE) --profile streamer down

setup:
	$(MAKE) schema
	$(MAKE) kafka-schema
	$(MAKE) gen
	$(MAKE) load

schema kafka-schema load airflow-wait demo-orphan demo-fix:
	$(CLUSTER) $@

gen:
	mkdir -p "$(DATA_DIR)"
	$(COMPOSE) run --rm --build --no-deps --user "$$(id -u):$$(id -g)" \
		--volume "$(DATA_DIR):/data" --entrypoint java backend -jar generator.jar /data

teardown: streamer-stop
	$(CLUSTER) teardown

streamer-start:
	$(COMPOSE) up -d --no-deps --no-build streamer

streamer-stop:
	$(COMPOSE) --profile streamer stop streamer
