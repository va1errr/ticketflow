# TicketFlow

Backend-сервис конкурентного бронирования билетов. Пользователь может найти мероприятие, удержать билеты и подтвердить тестовую оплату. Администратор управляет продажами и видит статистику.

**Java 25 · Spring Boot · PostgreSQL · JDBC / JPA · Flyway · Testcontainers**

Интеграционный тест отправляет 1000 HTTP-запросов на 100 билетов и проверяет 100 созданных броней, 900 бизнес-отказов и нулевой остаток. [Условия и результаты](docs/performance.md).

## Запуск

```bash
docker compose up --build -d
```

[Swagger UI](http://localhost:8080/swagger-ui/index.html) · [Health check](http://localhost:8080/actuator/health/readiness)

Для доступа администратора создай `.env` по образцу `.env.example`, заполни `TICKETFLOW_ADMIN_EMAIL` и `TICKETFLOW_ADMIN_PASSWORD` и запусти Compose. Для повторного запуска существующего контейнера с новой конфигурацией используй `docker compose up -d`. Общий ключ JWT для нескольких экземпляров или сохранения токенов после перезапуска можно сгенерировать командой `openssl rand -hex 32` и записать в `TICKETFLOW_JWT_SECRET`.

## Пример

В Swagger получи JWT администратора через `POST /api/v1/auth/login`, вставь его в `Authorize`, создай мероприятие и открой продажи. Затем зарегистрируй покупателя, замени JWT в `Authorize` и отправь запрос с ключом идемпотентности.

```http
POST /api/v1/reservations
Authorization: Bearer <token>
Idempotency-Key: example-1
Content-Type: application/json

{"eventId":1,"quantity":2}
```

Бронь действует 15 минут. `POST /api/v1/reservations/{id}/pay` подтверждает тестовую оплату. `POST /api/v1/reservations/{id}/cancel` возвращает билеты.

Повтори создание с тем же ключом. В ответе будет исходная бронь, а администратор увидит повтор в [метриках бронирования](docs/architecture.md#метрики-бронирования).

**Маршруты бронирования в Swagger**

![Swagger UI с маршрутами бронирования TicketFlow](docs/images/swagger-overview.jpg)

**Ответ каталога после брони двух билетов**

![HTTP 200 для мероприятия, доступно 98 из 100 билетов](docs/images/swagger-event-response.jpg)

## Проверка

```bash
./mvnw verify
```

Для тестов нужны JDK 25 и Docker.

[Архитектура и API](docs/architecture.md) · [Конкурентность и JDBC-лаборатория](docs/concurrency.md) · [Нагрузочные эксперименты](docs/performance.md)
