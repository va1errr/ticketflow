# TicketFlow

Backend-сервис конкурентного бронирования билетов. Пользователь может найти мероприятие, удержать билеты и подтвердить тестовую оплату. Администратор управляет продажами и видит статистику.

**Java 25 · Spring Boot · PostgreSQL · JDBC / JPA · Flyway · Testcontainers**

Интеграционный тест отправляет 1000 HTTP-запросов на 100 билетов и проверяет 100 созданных броней, 900 бизнес-отказов и нулевой остаток. [Условия и результаты](docs/performance.md).

## Быстрый запуск

Нужен запущенный Docker с Compose. Для запуска через Compose JDK на компьютере не требуется.

1. Склонируй проект и создай локальный файл настроек:

   ```bash
   git clone https://github.com/va1errr/ticketflow.git
   cd ticketflow
   cp .env.example .env
   ```

2. Чтобы пройти сценарий бронирования, задай в `.env` адрес `TICKETFLOW_ADMIN_EMAIL` и локальный пароль `TICKETFLOW_ADMIN_PASSWORD` (от 8 символов, не больше 72 байт). Не добавляй `.env` в Git. Без этих полей сервис запустится, но администратора для создания мероприятия не будет.
3. Собери контейнеры и дождись готовности приложения:

   ```bash
   docker compose up --build --wait
   ```

   [Swagger UI](http://localhost:8080/swagger-ui/index.html) · [Readiness](http://localhost:8080/actuator/health/readiness)

Если порт занят, поменяй `APP_PORT` или `POSTGRES_PORT` в `.env`. После правок файла выполни `docker compose up --wait`, чтобы Compose применил новые настройки. Для нескольких экземпляров или сохранения токенов после перезапуска задай постоянный `TICKETFLOW_JWT_SECRET`, например с помощью `openssl rand -hex 32`.

## Пример: забронировать два билета в Swagger

1. Выполни `POST /api/v1/auth/login` с email и паролем из `.env`. Вставь значение `accessToken` в **Authorize**.
2. Выполни `POST /api/v1/admin/events` со следующим телом. `startsAt` должен быть в будущем.

   ```json
   {
     "title": "TicketFlow demo",
     "description": "Local booking walkthrough",
     "location": "Demo hall",
     "startsAt": "2030-06-01T18:00:00Z",
     "capacity": 100,
     "price": 10.00
   }
   ```

3. Скопируй `id` из ответа и выполни `POST /api/v1/admin/events/{id}/open`.
4. Зарегистрируй покупателя с другим email через `POST /api/v1/auth/register`. Замени токен администратора в **Authorize** на `accessToken` покупателя.
5. Выполни `POST /api/v1/reservations`. В Swagger заполни поле `Idempotency-Key` значением `example-1`, а в теле запроса замени `1` на фактический ID мероприятия:

   ```json
   {"eventId": 1, "quantity": 2}
   ```

В ответе будет `201 Created`, ID брони и статус `PENDING`. Повтори запрос с тем же телом и ключом: ID не изменится, а `GET /api/v1/events/{id}` покажет `availableTickets: 98`, а не 96. Администратор также может увидеть повтор в [метриках](docs/architecture.md#метрики-бронирования).

По умолчанию бронь действует 15 минут. До истечения срока её можно подтвердить тестовой оплатой через `POST /api/v1/reservations/{id}/pay` или отменить через `POST /api/v1/reservations/{id}/cancel`. Здесь `id` — ID брони из ответа, а не ID мероприятия.

Остановить контейнеры, сохранив данные: `docker compose down`.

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
