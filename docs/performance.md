# Проверка конкурентности

## REST API

Интеграционный Java-тест запускает TicketFlow с PostgreSQL через Testcontainers. Он отправляет 1000 HTTP-запросов по одному билету на мероприятие вместимостью 100, до 32 запросов одновременно. Тест проверяет 100 ответов 201, 900 ответов 409 с `TICKETS_UNAVAILABLE` и нулевой остаток.

```bash
./mvnw -Dtest=TicketFlowTest#oneThousandRequestsCannotOversellAnEvent test
```

## JDBC

Один локальный прогон на Apple M4 с Java 25 и PostgreSQL 17.9. 1000 попыток, 50 JDBC-соединений и 100 билетов на мероприятие.

| Мероприятий | Стратегия | Брони | Бизнес-отказы | Исчерпан лимит повторов | p95, мс |
| ---: | --- | ---: | ---: | ---: | ---: |
| 1 | Atomic | 100 | 900 | 0 | 51,32 |
| 1 | Pessimistic | 100 | 900 | 0 | 89,56 |
| 1 | Optimistic | 100 | 899 | 1 | 148,18 |
| 10 | Atomic | 1000 | 0 | 0 | 23,09 |
| 10 | Pessimistic | 1000 | 0 | 0 | 26,84 |
| 10 | Optimistic | 966 | 0 | 34 | 126,94 |

Вместимость соблюдена во всех прогонах трёх стратегий. Наивный алгоритм создал две брони на один билет. [Запуск лаборатории](concurrency.md).

## Индекс истории

На 100 000 строк запрос последних 20 броней пользователя сменил `Seq Scan` с сортировкой на `Index Scan`. В одном прогоне PostgreSQL показал 3,248 мс до индекса и 0,071 мс после.

```bash
docker compose exec -T postgres sh -c 'psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < benchmarks/history-index.sql
docker compose exec -T postgres sh -c 'psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < benchmarks/check-invariants.sql
```

Вторая команда выводит мероприятия, для которых нарушено равенство вместимости и суммы свободных, забронированных и проданных билетов.
