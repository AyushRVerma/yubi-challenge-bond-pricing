package com.yubi.pricer.cli;

import com.yubi.pricer.api.BondPricingService;
import com.yubi.pricer.batch.BenchmarkTelemetry;
import com.yubi.pricer.curve.YieldCurve;
import com.yubi.pricer.elasticity.ElasticityPoint;
import com.yubi.pricer.elasticity.ElasticityReport;
import com.yubi.pricer.engine.PricingResult;
import com.yubi.pricer.io.EvaluationJsonCodec;
import com.yubi.pricer.io.EvaluationPayload;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

/**
 * Main CLI entrypoint executing end-to-end bond pricing, curve bootstrapping,
 * price elasticity analysis, invariant self-verification, and latency benchmarking.
 */
public final class BondPricerCli {

    public record ExecutionReport(
            LocalDate tradeDate,
            String curveId,
            List<PricingResult> valuations,
            ElasticityReport elasticityReport,
            BenchmarkTelemetry benchmark,
            boolean invariantsPassed
    ) {
    }

    public static void main(String[] args) throws Exception {
        Path inputPath = Path.of("data/sample-evaluation.json");
        Path outputPath = Path.of("output/report.json");
        int benchmarkCount = 10_000;
        int threads = Math.max(2, Runtime.getRuntime().availableProcessors());

        for (int i = 0; i < args.length; i++) {
            if (i + 1 >= args.length) {
                throw new IllegalArgumentException("Missing value for argument: " + args[i]);
            }
            switch (args[i]) {
                case "--input" -> inputPath = Path.of(args[++i]);
                case "--output" -> outputPath = Path.of(args[++i]);
                case "--benchmark-count" -> benchmarkCount = Integer.parseInt(args[++i]);
                case "--threads" -> threads = Integer.parseInt(args[++i]);
                default -> throw new IllegalArgumentException("Unknown argument: " + args[i]);
            }
        }

        EvaluationPayload payload = EvaluationJsonCodec.readPayload(inputPath);
        BondPricingService service = new BondPricingService();
        BondPricingService.EvaluationOutcome outcome = service.evaluate(payload);
        YieldCurve curve = service.buildCurve(payload);
        BenchmarkTelemetry telemetry = service.runSyntheticBenchmark(
                payload.tradeDate(), curve, benchmarkCount, threads);

        ExecutionReport report = new ExecutionReport(
                outcome.tradeDate(),
                outcome.curveId(),
                outcome.valuations(),
                outcome.elasticityReport(),
                telemetry,
                outcome.invariantsPassed()
        );
        EvaluationJsonCodec.writeReport(outputPath, report);

        printSummary(report, outputPath);
        if (!outcome.invariantsPassed()) {
            System.exit(1);
        }
    }

    private static void printSummary(ExecutionReport report, Path outputPath) {
        System.out.println("====================================================================================");
        System.out.println(" YUBI HIGH-PRECISION BOND PRICING ENGINE — EVALUATION & BENCHMARK REPORT");
        System.out.println("====================================================================================");
        System.out.printf(" Trade Date: %s | Curve: %s | Runtime Invariants: %s%n%n",
                report.tradeDate(), report.curveId(), report.invariantsPassed() ? "PASSED" : "FAILED");

        System.out.println("--- Bond Valuations & Risk Sensitivities ---");
        System.out.printf("%-16s %10s %10s %9s %9s %9s %8s %9s %7s%n",
                "Bond ID", "Clean%", "Dirty%", "Accrued%", "YTM%", "YTW%", "ModDur", "Convex", "ExDiv");
        for (PricingResult r : report.valuations()) {
            BigDecimal accruedPct = r.dirtyPricePct().subtract(r.cleanPricePct());
            System.out.printf("%-16s %10.4f %10.4f %9.4f %9.4f %9.4f %8.4f %9.2f %7s%n",
                    r.bondId(),
                    r.cleanPricePct().setScale(4, RoundingMode.HALF_EVEN),
                    r.dirtyPricePct().setScale(4, RoundingMode.HALF_EVEN),
                    accruedPct.setScale(4, RoundingMode.HALF_EVEN),
                    r.yieldToMaturity().multiply(BigDecimal.valueOf(100)).setScale(4, RoundingMode.HALF_EVEN),
                    r.yieldToWorst().multiply(BigDecimal.valueOf(100)).setScale(4, RoundingMode.HALF_EVEN),
                    r.modifiedDuration().setScale(4, RoundingMode.HALF_EVEN),
                    r.convexity().setScale(2, RoundingMode.HALF_EVEN),
                    r.exDividend());
        }

        if (report.elasticityReport() != null) {
            ElasticityReport el = report.elasticityReport();
            System.out.println("\n--- Price Elasticity of Demand & Book Clearing ---");
            System.out.printf(" Target Bond: %s | Regime: %s | Point Eps_d: %.4f | Yield Eps_y: %.4f%n",
                    el.bondId(), el.demandRegime(), el.pointElasticity(), el.yieldElasticity());
            System.out.printf(" Clearing Price%%: %.4f | Oversubscription: %.2fx%n",
                    el.clearingPricePct(), el.oversubscriptionRatio());
            System.out.printf(" %8s %10s %9s %14s %10s%n", "ShockBps", "Price%", "Yield%", "Quantity", "ArcEps");
            for (ElasticityPoint pt : el.shockLadder()) {
                System.out.printf(" %8s %10.4f %9.4f %14.2f %10.4f%n",
                        pt.shockBps().toPlainString(),
                        pt.pricePct().setScale(4, RoundingMode.HALF_EVEN),
                        pt.yield().multiply(BigDecimal.valueOf(100)).setScale(4, RoundingMode.HALF_EVEN),
                        pt.quantity().setScale(2, RoundingMode.HALF_EVEN),
                        pt.arcElasticity().setScale(4, RoundingMode.HALF_EVEN));
            }
        }

        BenchmarkTelemetry bm = report.benchmark();
        System.out.println("\n--- High-Throughput Batch Benchmark (Out-of-Sample Synthetic Portfolio) ---");
        System.out.printf(" Warmup: %d | Batch: %d bonds | Threads: %d%n",
                bm.warmupCount(), bm.batchSize(), bm.threads());
        System.out.printf(" Exact DECIMAL128 : %.2f ms | %.0f bonds/sec | P50=%.2f us | P95=%.2f us | P99=%.2f us%n",
                bm.totalExactMs(), bm.exactBondsPerSec(), bm.exactP50Us(), bm.exactP95Us(), bm.exactP99Us());
        System.out.printf(" Fast Primitive   : %.2f ms | %.0f bonds/sec | P50=%.2f us | P95=%.2f us | P99=%.2f us%n",
                bm.totalFastMs(), bm.fastBondsPerSec(), bm.fastP50Us(), bm.fastP95Us(), bm.fastP99Us());
        System.out.printf(" Fast-vs-Exact Speedup: %.2fx | Max Price Delta: %.3e %% par%n",
                bm.speedupFactor(), bm.maxExactVsFastDiffPct());
        System.out.println(" Full JSON Report written to: " + outputPath);
        System.out.println("====================================================================================");
    }
}
