import json
import os
from datetime import datetime, timedelta, timezone
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import uuid4


def call(method, path, data=None, token=None, key=None):
    base_url = os.getenv("BASE_URL", "http://localhost:8080").rstrip("/")
    headers = {}
    if data is not None:
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if key:
        headers["Idempotency-Key"] = key

    body = json.dumps(data).encode("utf-8") if data is not None else None
    request = Request(f"{base_url}/api/v1{path}", data=body, headers=headers, method=method)
    try:
        with urlopen(request, timeout=10) as response:
            return json.load(response)
    except HTTPError as error:
        detail = error.read().decode("utf-8")
        raise SystemExit(f"{method} {path} → {error.code}\n{detail}") from error


def main():
    email = os.getenv("TICKETFLOW_ADMIN_EMAIL")
    password = os.getenv("TICKETFLOW_ADMIN_PASSWORD")
    if not email or not password:
        raise SystemExit("Задайте TICKETFLOW_ADMIN_EMAIL и TICKETFLOW_ADMIN_PASSWORD")

    admin = call("POST", "/auth/login", {"email": email, "password": password})["accessToken"]
    buyer = call("POST", "/auth/register", {
        "email": f"demo-{uuid4()}@ticketflow.test",
        "password": str(uuid4()),
    })["accessToken"]
    event = call("POST", "/admin/events", {
        "title": "Джаз в городе",
        "description": "Вечерний концерт",
        "location": "Казань",
        "startsAt": (datetime.now(timezone.utc) + timedelta(days=1)).isoformat(),
        "capacity": 100,
        "price": 1200,
    }, admin)
    event_id = event["id"]
    call("POST", f"/admin/events/{event_id}/open", token=admin)

    key = str(uuid4())
    booking = {"eventId": event_id, "quantity": 2}
    reservation = call("POST", "/reservations", booking, buyer, key)
    if call("POST", "/reservations", booking, buyer, key) != reservation:
        raise SystemExit("Ответ повторного запроса отличается")
    call("POST", f"/reservations/{reservation['id']}/pay", token=buyer)

    stats = call("GET", f"/admin/events/{event_id}/statistics", token=admin)
    print(f"Мероприятие {event_id}, бронь {reservation['id']}")
    print(f"Продано {stats['soldTickets']}, доступно {stats['availableTickets']}, выручка {stats['revenue']}")


if __name__ == "__main__":
    main()
