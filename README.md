# TicketFlow

Backend-сервис конкурентного бронирования билетов. Пользователь может найти мероприятие, удержать билеты и подтвердить тестовую оплату. Администратор управляет продажами и видит статистику.

**Java 25 · Spring Boot · PostgreSQL · JDBC / JPA · Flyway · Testcontainers · k6**

В нагрузочном сценарии на 100 билетов сервис обработал 1000 запросов: 100 созданных броней, 900 бизнес-отказов, нулевой остаток и 0 технических ошибок. [Условия и результаты измерений](docs/performance.md).

## Запуск

```bash
docker compose up --build -d
```

[Swagger UI](http://localhost:8080/swagger-ui/index.html) · [Health check](http://localhost:8080/actuator/health/readiness)

Для доступа администратора создай `.env` по образцу `.env.example`, заполни `TICKETFLOW_ADMIN_EMAIL` и `TICKETFLOW_ADMIN_PASSWORD` и запусти Compose. Для повторного запуска существующего контейнера с новой конфигурацией используй `docker compose up -d`. Общий ключ JWT для нескольких экземпляров или сохранения токенов после перезапуска можно сгенерировать командой `openssl rand -hex 32` и записать в `TICKETFLOW_JWT_SECRET`.

## Пример

В Swagger войди через `POST /api/v1/auth/login`, создай мероприятие и открой продажи. Зарегистрируй покупателя, затем отправь запрос с его JWT и ключом идемпотентности.

```http
POST /api/v1/reservations
Authorization: Bearer <token>
Idempotency-Key: example-1
Content-Type: application/json

{"eventId":1,"quantity":2}
```

Бронь действует 15 минут. `POST /api/v1/reservations/{id}/pay` подтверждает тестовую оплату. `POST /api/v1/reservations/{id}/cancel` возвращает билеты. Скрипт `python3 scripts/demo.py` выполняет сценарий целиком с учётными данными администратора из окружения.

## Проверка

```bash
./mvnw verify
docker compose --profile benchmark run --rm k6 run /benchmarks/reservations.js
```

Для тестов нужны JDK 25 и Docker. Для k6 нужны запущенное приложение и данные администратора в `.env`.

[Архитектура и API](docs/architecture.md) · [Конкурентность и JDBC-лаборатория](docs/concurrency.md) · [Нагрузочные эксперименты](docs/performance.md)
