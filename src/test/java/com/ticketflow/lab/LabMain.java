package com.ticketflow.lab;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.ticketflow.lab.JdbcReservationLab.Booking;
import com.ticketflow.lab.JdbcReservationLab.Outcome;
import com.ticketflow.lab.JdbcReservationLab.Strategy;

public class LabMain {
    public static void main(String[] args) throws Exception {
        Strategy strategy = args.length == 0 ? Strategy.ATOMIC
                : Strategy.valueOf(args[0].toUpperCase(Locale.ROOT));
        int requests = argument(args, 1, 1_000);
        int workers = argument(args, 2, 50);
        int capacity = argument(args, 3, 100);
        int events = argument(args, 4, 1);

        if (strategy == Strategy.NAIVE) {
            requests = workers = 2;
            capacity = events = 1;
        }

        String url = env("DB_URL", "jdbc:postgresql://localhost:" + env("POSTGRES_PORT", "5432")
                + "/" + env("POSTGRES_DB", "postgres"));
        var lab = new JdbcReservationLab(url, env("POSTGRES_USER", "postgres"), env("POSTGRES_PASSWORD", "postgres"));
        lab.createTables();

        long[] ids = new long[events];
        for (int index = 0; index < events; index++) {
            ids[index] = lab.createEvent(capacity);
        }

        Result result = run(lab, strategy, ids, requests, Math.min(workers, requests));
        print(lab, strategy, ids, result);
    }

    private static Result run(JdbcReservationLab lab, Strategy strategy, long[] ids, int requests, int workers)
            throws Exception {
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch reads = new CountDownLatch(2);
        AtomicInteger cursor = new AtomicInteger();
        Runnable afterRead = strategy == Strategy.NAIVE ? () -> {
            reads.countDown();
            await(reads);
        } : () -> {};

        try (var executor = Executors.newFixedThreadPool(workers)) {
            var futures = new ArrayList<Future<List<Sample>>>();
            for (int worker = 0; worker < workers; worker++) {
                futures.add(executor.submit(() -> {
                    try (var connection = lab.connect()) {
                        ready.countDown();
                        await(start);
                        var samples = new ArrayList<Sample>();
                        for (int index; (index = cursor.getAndIncrement()) < requests; ) {
                            long before = System.nanoTime();
                            Booking booking = lab.reserve(connection, ids[index % ids.length], strategy, afterRead,
                                    () -> {});
                            samples.add(new Sample(booking, System.nanoTime() - before));
                        }
                        return samples;
                    } catch (SQLException exception) {
                        throw new IllegalStateException("Ошибка PostgreSQL", exception);
                    }
                }));
            }

            long before;
            try {
                await(ready);
            } finally {
                before = System.nanoTime();
                start.countDown();
            }
            var samples = new ArrayList<Sample>();
            for (var future : futures) {
                samples.addAll(future.get(120, TimeUnit.SECONDS));
            }
            return new Result(samples, System.nanoTime() - before);
        }
    }

    private static void print(JdbcReservationLab lab, Strategy strategy, long[] ids, Result result)
            throws SQLException {
        int available = 0;
        boolean consistent = true;
        for (long id : ids) {
            var stock = lab.stock(id);
            available += stock.available();
            consistent &= stock.consistent();
        }

        var samples = result.samples();
        var latencies = samples.stream().mapToLong(Sample::nanos).sorted().toArray();
        long created = count(samples, Outcome.CREATED);
        long unavailable = count(samples, Outcome.UNAVAILABLE);
        long exhausted = count(samples, Outcome.CONFLICT);
        int conflicts = samples.stream().map(Sample::booking).mapToInt(Booking::conflicts).sum();
        double average = samples.stream().mapToLong(Sample::nanos).average().orElseThrow() / 1_000_000;
        System.out.printf(Locale.ROOT, """
                %s requests=%d created=%d unavailable=%d exhausted=%d conflicts=%d available=%d consistent=%b
                throughput=%.1f ops/s avg=%.2f ms p50=%.2f ms p95=%.2f ms p99=%.2f ms%n""",
                strategy, samples.size(), created, unavailable, exhausted, conflicts, available, consistent,
                samples.size() * 1_000_000_000.0 / result.nanos(), average,
                percentile(latencies, 0.50), percentile(latencies, 0.95), percentile(latencies, 0.99));
        if (strategy != Strategy.NAIVE && !consistent) {
            throw new IllegalStateException("Нарушен инвариант вместимости");
        }
    }

    private static long count(List<Sample> samples, Outcome outcome) {
        return samples.stream().filter(sample -> sample.booking().outcome() == outcome).count();
    }

    private static double percentile(long[] sorted, double percentile) {
        int index = (int) Math.ceil(sorted.length * percentile) - 1;
        return sorted[index] / 1_000_000.0;
    }

    private static int argument(String[] args, int index, int defaultValue) {
        int value = args.length > index ? Integer.parseInt(args[index]) : defaultValue;
        if (value < 1) {
            throw new IllegalArgumentException("Аргумент должен быть положительным");
        }
        return value;
    }

    private static String env(String key, String defaultValue) {
        return System.getenv().getOrDefault(key, defaultValue);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Истекло время ожидания потоков");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private record Sample(Booking booking, long nanos) {
    }

    private record Result(List<Sample> samples, long nanos) {
    }
}
