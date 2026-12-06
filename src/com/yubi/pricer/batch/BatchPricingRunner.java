package com.yubi.pricer.batch;

import com.yubi.pricer.curve.YieldCurve;
import com.yubi.pricer.engine.BondPricingEngine;
import com.yubi.pricer.engine.FastPricingResult;
import com.yubi.pricer.engine.PricingResult;
import com.yubi.pricer.model.BondTermSheet;
import com.yubi.pricer.model.CashFlow;
import com.yubi.pricer.schedule.ScheduleGenerator;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Lock-free partitioned batch executor that pre-allocates disjoint result slots
 * to guarantee deterministic ordering and zero contention across worker threads.
 */
public final class BatchPricingRunner {

    private final BondPricingEngine engine = new BondPricingEngine();

    public PricingResult[] priceBatchExact(
            List<BondTermSheet> bonds,
            LocalDate tradeDate,
            YieldCurve curve,
            int threads) {
        int n = bonds.size();
        PricingResult[] results = new PricingResult[n];
        if (n == 0) {
            return results;
        }
        if (threads <= 1 || n < 64) {
            for (int i = 0; i < n; i++) {
                results[i] = engine.price(bonds.get(i), tradeDate, curve);
            }
            return results;
        }
        runPartitioned(n, threads, (start, end) -> {
            for (int i = start; i < end; i++) {
                results[i] = engine.price(bonds.get(i), tradeDate, curve);
            }
        });
        return results;
    }

    public BenchmarkTelemetry runBenchmark(
            List<BondTermSheet> bonds,
            LocalDate tradeDate,
            YieldCurve curve,
            int threads,
            int warmupCount) {
        int n = bonds.size();
        if (n == 0) {
            throw new IllegalArgumentException("Benchmark requires non-empty bond list");
        }
        int effectiveThreads = Math.max(1, threads);

        // Pre-build schedules for fair fast-path comparison (production schedule cache model)
        @SuppressWarnings("unchecked")
        List<CashFlow>[] schedules = new List[n];
        for (int i = 0; i < n; i++) {
            schedules[i] = ScheduleGenerator.generate(bonds.get(i));
        }

        // Explicit JVM JIT warmup phase before timing
        int warm = Math.min(warmupCount, Math.max(1000, n / 2));
        for (int i = 0; i < warm; i++) {
            int idx = i % n;
            engine.priceWithSchedule(bonds.get(idx), schedules[idx], tradeDate, curve);
            engine.priceFast(bonds.get(idx), schedules[idx], tradeDate, curve);
        }

        PricingResult[] exactResults = new PricingResult[n];
        long[] exactLatenciesNs = new long[n];
        long exactStartNs = System.nanoTime();
        runPartitioned(n, effectiveThreads, (start, end) -> {
            for (int i = start; i < end; i++) {
                long t0 = System.nanoTime();
                exactResults[i] = engine.priceWithSchedule(bonds.get(i), schedules[i], tradeDate, curve);
                exactLatenciesNs[i] = System.nanoTime() - t0;
            }
        });
        long exactTotalNs = System.nanoTime() - exactStartNs;

        FastPricingResult[] fastResults = new FastPricingResult[n];
        long[] fastLatenciesNs = new long[n];
        long fastStartNs = System.nanoTime();
        runPartitioned(n, effectiveThreads, (start, end) -> {
            for (int i = start; i < end; i++) {
                long t0 = System.nanoTime();
                fastResults[i] = engine.priceFast(bonds.get(i), schedules[i], tradeDate, curve);
                fastLatenciesNs[i] = System.nanoTime() - t0;
            }
        });
        long fastTotalNs = System.nanoTime() - fastStartNs;

        double maxDiffPct = 0.0;
        for (int i = 0; i < n; i++) {
            double face = bonds.get(i).faceValue().doubleValue();
            double diffPct = Math.abs(exactResults[i].dirtyPrice().doubleValue() - fastResults[i].dirtyPrice()) * 100.0 / face;
            if (diffPct > maxDiffPct) {
                maxDiffPct = diffPct;
            }
        }

        Arrays.sort(exactLatenciesNs);
        Arrays.sort(fastLatenciesNs);

        double exactMs = exactTotalNs / 1_000_000.0;
        double fastMs = fastTotalNs / 1_000_000.0;
        double exactThroughput = n / (exactTotalNs / 1_000_000_000.0);
        double fastThroughput = n / (fastTotalNs / 1_000_000_000.0);
        double speedup = exactTotalNs / (double) Math.max(1L, fastTotalNs);

        return new BenchmarkTelemetry(
                warm,
                n,
                effectiveThreads,
                exactMs,
                exactThroughput,
                percentileUs(exactLatenciesNs, 0.50),
                percentileUs(exactLatenciesNs, 0.95),
                percentileUs(exactLatenciesNs, 0.99),
                fastMs,
                fastThroughput,
                percentileUs(fastLatenciesNs, 0.50),
                percentileUs(fastLatenciesNs, 0.95),
                percentileUs(fastLatenciesNs, 0.99),
                speedup,
                maxDiffPct
        );
    }

    @FunctionalInterface
    private interface RangeWorker {
        void process(int startInclusive, int endExclusive);
    }

    private static void runPartitioned(int size, int threads, RangeWorker worker) {
        if (threads <= 1 || size < 64) {
            worker.process(0, size);
            return;
        }
        int workers = Math.min(threads, size);
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        try {
            int chunk = (size + workers - 1) / workers;
            List<Callable<Void>> tasks = new ArrayList<>(workers);
            for (int t = 0; t < workers; t++) {
                int start = t * chunk;
                int end = Math.min(size, start + chunk);
                if (start < end) {
                    tasks.add(() -> {
                        worker.process(start, end);
                        return null;
                    });
                }
            }
            List<Future<Void>> futures = pool.invokeAll(tasks);
            for (Future<Void> future : futures) {
                future.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Batch execution interrupted", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Batch execution failed", e.getCause());
        } finally {
            pool.shutdown();
        }
    }

    private static double percentileUs(long[] sortedNs, double quantile) {
        if (sortedNs.length == 0) {
            return 0.0;
        }
        int idx = (int) Math.min(sortedNs.length - 1, Math.max(0, Math.ceil(quantile * sortedNs.length) - 1));
        return sortedNs[idx] / 1_000.0;
    }
}
