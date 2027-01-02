import json
from os import environ
from pathlib import Path
from string import Template


def substitute(value):
    return Template(value).substitute(environ) if isinstance(value, str) else value


def render(fields):
    return {substitute(key): substitute(value) for key, value in fields.items()}


def load_template(name):
    return json.loads((Path("templates") / name).read_text(), object_hook=render)


connections = load_template("connections.json")
connections["energosbyt_ch"]["port"] = int(connections["energosbyt_ch"]["port"])
Path("connections.json").write_text(json.dumps(connections))

passwords = load_template("passwords.json")
Path(environ["AIRFLOW__CORE__SIMPLE_AUTH_MANAGER_PASSWORDS_FILE"]).write_text(json.dumps(passwords))
