"""Checks the running application from outside, like a user, and how its containers are set up.

Usage: python smoke_test.py (after "docker compose up -d --wait"). Needs only Python and Docker.
It creates three users, moves money and causes an alert, so never run it on a server with real users.
"""

import base64
import json
import random
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

HERE = Path(__file__).resolve().parent
ENV = dict(line.split("=", 1) for line in (HERE / ".env").read_text().splitlines() if "=" in line and line[0] != "#")
URL = ENV["PUBLIC_URL"]


def call(method, path, body=None, token=None, headers=None):
    headers = {"Content-Type": "application/json", **(headers or {})}
    if token:
        headers["Authorization"] = "Bearer " + token
    if isinstance(body, dict):
        body = json.dumps(body).encode()
    request = urllib.request.Request(URL + path, body, headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=20) as answer:
            return answer.status, answer.headers, answer.read().decode()
    except urllib.error.HTTPError as error:
        return error.code, error.headers, error.read().decode()


def compose(*args):
    command = ["docker", "compose", "-f", str(HERE / "compose.yaml"), *args]
    return subprocess.run(command, capture_output=True, text=True, encoding="utf-8", check=True).stdout


def check(name, ok, detail=""):
    print(("ok    " if ok else "FAIL  ") + name + ("" if ok else f": {detail}"))
    if not ok:
        sys.exit(1)


def expect(name, answer, status):
    check(name, answer[0] == status, f"HTTP {answer[0]} instead of {status}: {answer[2][:300]}")
    return json.loads(answer[2]) if answer[2][:1] == "{" else answer[2]


def frontend():
    for path in ("/", "/history"):
        status, headers, body = call("GET", path)
        check(f"{path} shows the frontend", status == 200 and '<div id="root">' in body, status)
        secure = (
            "default-src 'self'" in headers.get("Content-Security-Policy", "")
            and headers.get("X-Content-Type-Options") == "nosniff"
            and headers.get("X-Frame-Options") == "DENY"
            and headers.get("Referrer-Policy") == "same-origin"
        )
        check(f"{path} has the security headers", secure, dict(headers))
        hsts = "Strict-Transport-Security" in headers
        check(f"{path} has HSTS only with HTTPS", hsts == URL.startswith("https"), dict(headers))
    script = body.split('src="')[1].split('"')[0]
    check("the script of the page exists", call("GET", script)[0] == 200, script)
    check("a missing script is 404", call("GET", "/assets/missing.js")[0] == 404)


def user(name):
    """Registers and logs in. Returns email, phone number, access token and password."""
    email = f"{name.lower()}-{uuid.uuid4().hex[:8]}@example.com"
    phone = "09" + "".join(random.choices("0123456789", k=8))
    password = "Smoke-" + uuid.uuid4().hex[:12] + "1"
    account = {"email": email, "phone": phone, "fullName": name, "password": password}
    expect(f"{name} registers", call("POST", "/api/v1/auth/register", account), 201)
    # A browser sends the Origin header with every POST. The backend refuses unknown ones.
    login = call("POST", "/api/v1/auth/login", {"email": email, "password": password}, headers={"Origin": URL})
    return email, phone, expect(f"{name} logs in", login, 200)["accessToken"], password


def new_key():
    return {"Idempotency-Key": str(uuid.uuid4())}


def money():
    """Returns the email of the receiver and a password that must not be in the logs."""
    _, _, alice, password = user("Alice")
    bob_email, bob_phone, bob, _ = user("Bob")

    topup = expect("top-up is created", call("POST", "/api/v1/topups", {"amount": 200000}, alice, new_key()), 201)
    check("the payment page has the public address", topup["paymentUrl"].startswith(URL + "/"), topup["paymentUrl"])
    form = {"Content-Type": "application/x-www-form-urlencoded"}
    paid = call("POST", topup["paymentUrl"][len(URL):], b"result=SUCCESS", headers=form)
    check("the mock gateway reaches the wallet", "HTTP 200" in expect("the mock payment works", paid, 200), paid[2])

    expect("PIN is set", call("PUT", "/api/v1/users/me/pin", {"newPin": "246810"}, alice), 204)
    transfer = {"toPhone": bob_phone, "amount": 50000, "note": "smoke test", "pin": "246810"}
    expect("transfer succeeds", call("POST", "/api/v1/transfers", transfer, alice, new_key()), 201)
    for name, token, balance in (("Alice", alice, 150000), ("Bob", bob, 50000)):
        wallet = expect(f"{name} reads the balance", call("GET", "/api/v1/wallets/me", token=token), 200)
        check(f"{name} has {balance}", wallet["balance"] == balance, wallet)
    return bob_email, password


def emails(address):
    expect("emails need a password", call("GET", "/mail/api/v1/messages"), 401)
    credentials = base64.b64encode(f"demo:{ENV['MAILPIT_PASSWORD']}".encode()).decode()
    search = "/mail/api/v1/search?query=" + urllib.parse.quote("to:" + address)
    found = 0
    for _ in range(30):
        status, _, body = call("GET", search, headers={"Authorization": "Basic " + credentials})
        if status != 200:
            check("emails can be read with the password", False, f"HTTP {status}: {body[:300]}")
        found = json.loads(body)["messages_count"]
        if found:
            break
        time.sleep(1)
    check("Bob gets one email", found == 1, f"{found} emails")


def grafana(path):
    credentials = base64.b64encode(f"admin:{ENV['GRAFANA_PASSWORD']}".encode()).decode()
    status, _, body = call("GET", "/grafana/api" + path, headers={"Authorization": "Basic " + credentials})
    if status != 200:
        check(f"Grafana answers {path}", False, f"HTTP {status}: {body[:300]}")
    return json.loads(body)


def eventually(question, seconds):
    """Asks until the answer is not empty. Prometheus reads the metrics only every 15 seconds."""
    end = time.monotonic() + seconds
    while not (answer := question()) and time.monotonic() < end:
        time.sleep(2)
    return answer


def monitoring():
    for path in ("/api/search", "/api/datasources/proxy/uid/prometheus/api/v1/query?query=up"):
        check("Grafana needs a login", call("GET", "/grafana" + path)[0] == 401, path)
    check("the dashboard exists", grafana("/dashboards/uid/mini-wallet")["dashboard"]["panels"])

    names = re.findall(r"- alert: (\w+)", (HERE / "monitoring/prometheus/alerts.yml").read_text(encoding="utf-8"))
    runbook = (HERE.parent / "docs/runbook.md").read_text(encoding="utf-8").splitlines()
    missing = [name for name in names if f"### {name}" not in runbook]
    check(f"the runbook explains all {len(names)} alerts", names and not missing, missing)

    # A name with a mistake would never cause an error, only an empty panel or an alert that never fires.
    used = set()
    for file in ("prometheus/alerts.yml", "grafana/dashboards/mini-wallet.json"):
        text = (HERE / "monitoring" / file).read_text(encoding="utf-8")
        used |= set(re.findall(r"\b(?:wallet|http|jvm|hikaricp)_\w+", text))
    prometheus = "/datasources/proxy/uid/prometheus/api/v1"
    missing = used
    for _ in range(30):
        missing = used - set(grafana(prometheus + "/label/__name__/values")["data"])
        if not missing:
            break
        time.sleep(2)
    check(f"Prometheus knows all {len(used)} metrics of the dashboard and the alerts", used and not missing, missing)

    # On purpose: the same refresh token twice, as if somebody had stolen it.
    email = f"carol-{uuid.uuid4().hex[:8]}@example.com"
    phone = "09" + "".join(random.choices("0123456789", k=8))
    account = {"email": email, "phone": phone, "fullName": "Carol", "password": "Smoke-password-1"}
    expect("Carol registers", call("POST", "/api/v1/auth/register", account), 201)
    login = {"email": email, "password": account["password"]}
    token = {"refreshToken": expect("Carol logs in", call("POST", "/api/v1/auth/login", login), 200)["refreshToken"]}
    expect("a refresh token works once", call("POST", "/api/v1/auth/refresh", token), 200)
    expect("a refresh token does not work twice", call("POST", "/api/v1/auth/refresh", token), 401)

    def alert():
        alerts = grafana("/alertmanager/alertmanager/api/v2/alerts")
        return "RefreshTokenReused" in [a["labels"]["alertname"] for a in alerts]

    check("the reused token causes an alert", eventually(alert, 90))


def protection(password):
    check("metrics are not public", "wallet_transfers_total" not in call("GET", "/actuator/prometheus")[2])
    containers = [json.loads(line) for line in compose("ps", "--format", "json").splitlines()]
    published = {c["Service"] for c in containers if any(p["PublishedPort"] for p in c["Publishers"] or [])}
    check("only Caddy has open ports", published == {"caddy"}, published)

    metrics = compose("exec", "-T", "backend", "wget", "-q", "-O", "-", "http://localhost:8081/actuator/prometheus")
    check("metrics count the transfer", 'wallet_transfers_total{result="SUCCESS"}' in metrics)
    sql = "SELECT DISTINCT usename FROM pg_stat_activity WHERE application_name LIKE 'PostgreSQL JDBC%'"
    users = compose("exec", "-T", "postgres", "psql", "-U", "wallet_owner", "-d", "wallet", "-Atc", sql)
    check("the application uses the restricted database user", users.split() == ["wallet_app"], users)

    logs = compose("logs", "--no-log-prefix", "backend")
    broken = [line for line in logs.splitlines() if line and not line.startswith("{")]
    check("logs are JSON", logs and not broken, broken[:1])
    check("logs contain no password and no email address", password not in logs and "@example.com" not in logs)


frontend()
receiver, secret = money()
emails(receiver)
monitoring()
protection(secret)
print("All checks passed")
