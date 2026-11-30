# Конкурентное бронирование

`capacity = available_tickets + pending + confirmed`. Частично сохранённая бронь или двойной возврат билетов нарушили бы эту формулу. Просроченная бронь учитывается как `PENDING` до обработки планировщиком.

## JDBC-лаборатория

```bash
docker compose up -d postgres
./mvnw dependency:build-classpath -DincludeArtifactIds=postgresql -Dmdep.outputFile=target/lab-classpath
java -cp "$(cat target/lab-classpath)" \
  src/test/java/com/ticketflow/lab/LabMain.java atomic 1000 50 100 1
```

Стратегии `naive`, `atomic`, `pessimistic` и `optimistic` выбираются первым аргументом. Остальные аргументы задают число запросов, число потоков, вместимость одного мероприятия и число мероприятий. Для подключения используются `DB_URL` и переменные `POSTGRES_*` из окружения. Лаборатория работает со схемой `ticketflow_lab`.

| Стратегия | Поведение |
| --- | --- |
| Наивное чтение и запись | Два потока читают остаток 1, записывают 0 и создают две брони. Барьер делает гонку воспроизводимой. |
| Atomic SQL Update | Условный `UPDATE` списывает остаток только при достаточном количестве билетов. Одна строка означает успешное списание. |
| Pessimistic Locking | `SELECT … FOR UPDATE` удерживает блокировку между чтением и записью. |
| Optimistic Locking | Запись проверяет `version`. Конфликт приводит к новой транзакции с лимитом 16 попыток. |

В API выбрал Atomic SQL Update. Списание и создание брони идут в одной транзакции, а цена берётся из `RETURNING`. При отмене, оплате и истечении блокируется строка брони, переход проверяется по статусу и времени PostgreSQL. [Замеры](performance.md).
