package com.yubi.pricer.api;

import com.yubi.pricer.batch.BatchPricingRunner;
import com.yubi.pricer.batch.BenchmarkTelemetry;
import com.yubi.pricer.curve.InterpolationMethod;
import com.yubi.pricer.curve.ParToZeroBootstrapper;
import com.yubi.pricer.curve.YieldCurve;
import com.yubi.pricer.elasticity.ElasticityReport;
import com.yubi.pricer.elasticity.PriceElasticityEngine;
import com.yubi.pricer.engine.BondPricingEngine;
import com.yubi.pricer.engine.PricingResult;
import com.yubi.pricer.io.EvaluationPayload;
import com.yubi.pricer.io.SyntheticBondGenerator;
import com.yubi.pricer.model.BondTermSheet;
import com.yubi.pricer.model.CashFlow;
import com.yubi.pricer.schedule.ScheduleGenerator;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Shared application orchestration service used by both the CLI runner and Spring Boot REST endpoints.
 */
@Service
public class BondPricingService {

    private final BondPricingEngine pricingEngine = new BondPricingEngine();
    private final PriceElasticityEngine elasticityEngine = new PriceElasticityEngine();
    private final BatchPricingRunner batchRunner = new BatchPricingRunner();

    public record EvaluationOutcome(
            LocalDate tradeDate,
            String curveId,
            List<PricingResult> valuations,
            ElasticityReport elasticityReport,
            boolean invariantsPassed
    ) {
    }

    public record BatchOutcome(
            LocalDate tradeDate,
            String curveId,
            int bondCount,
            int threads,
            double elapsedMs,
            double bondsPerSec,
            List<PricingResult> valuations
    ) {
    }

    public YieldCurve buildCurve(EvaluationPayload payload) {
        if (payload == null || payload.tradeDate() == null) {
            throw new IllegalArgumentException("EvaluationPayload and tradeDate are required");
        }
        InterpolationMethod interp = payload.interpolation() != null
                ? payload.interpolation()
                : InterpolationMethod.LOG_LINEAR_DF;

        if (payload.parQuotes() != null && !payload.parQuotes().isEmpty()) {
            return ParToZeroBootstrapper.bootstrap(
                    payload.curveId() != null ? payload.curveId() : "PAR-BOOTSTRAPPED",
                    payload.tradeDate(),
                    interp,
                    payload.parQuotes());
        }
        if (payload.zeroPoints() != null && !payload.zeroPoints().isEmpty()) {
            return YieldCurve.fromZeroRates(
                    payload.curveId() != null ? payload.curveId() : "ZERO-CURVE",
                    payload.tradeDate(),
                    interp,
                    payload.zeroPoints());
        }
        throw new IllegalArgumentException("Either parQuotes or zeroPoints must be provided");
    }

    public EvaluationOutcome evaluate(EvaluationPayload payload) {
        if (payload.bonds() == null || payload.bonds().isEmpty()) {
            throw new IllegalArgumentException("At least one bond term sheet is required");
        }
        YieldCurve curve = buildCurve(payload);
        List<PricingResult> valuations = new ArrayList<>(payload.bonds().size());
        for (BondTermSheet bond : payload.bonds()) {
            valuations.add(pricingEngine.price(bond, payload.tradeDate(), curve));
        }
        ElasticityReport elasticity = buildElasticityReport(payload, valuations);
        int threads = Math.max(2, Runtime.getRuntime().availableProcessors());
        boolean invariantsOk = verifyRuntimeInvariants(payload.bonds(), valuations, payload.tradeDate(), curve, threads);
        return new EvaluationOutcome(payload.tradeDate(), curve.curveId(), valuations, elasticity, invariantsOk);
    }

    public BatchOutcome priceBatch(EvaluationPayload payload, int threads) {
        if (payload.bonds() == null || payload.bonds().isEmpty()) {
            throw new IllegalArgumentException("At least one bond term sheet is required");
        }
        int effectiveThreads = Math.max(1, Math.min(threads, 32));
        YieldCurve curve = buildCurve(payload);
        long startNs = System.nanoTime();
        PricingResult[] results = batchRunner.priceBatchExact(
                payload.bonds(), payload.tradeDate(), curve, effectiveThreads);
        long elapsedNs = System.nanoTime() - startNs;
        double elapsedMs = elapsedNs / 1_000_000.0;
        double throughput = payload.bonds().size() / Math.max(1e-9, elapsedNs / 1_000_000_000.0);
        return new BatchOutcome(
                payload.tradeDate(),
                curve.curveId(),
                results.length,
                effectiveThreads,
                elapsedMs,
                throughput,
                List.of(results));
    }

    public BenchmarkTelemetry runSyntheticBenchmark(
            LocalDate tradeDate,
            YieldCurve curve,
            int count,
            int threads) {
        int clampedCount = Math.max(100, Math.min(count, 100_000));
        int effectiveThreads = Math.max(1, Math.min(threads, 32));
        List<BondTermSheet> synthetic = SyntheticBondGenerator.generate(clampedCount, tradeDate, 42L);
        return batchRunner.runBenchmark(synthetic, tradeDate, curve, effectiveThreads, Math.min(2_000, clampedCount / 2));
    }

    public boolean verifyRuntimeInvariants(
            List<BondTermSheet> bonds,
            List<PricingResult> valuations,
            LocalDate tradeDate,
            YieldCurve curve,
            int threads) {
        for (int i = 0; i < bonds.size(); i++) {
            BondTermSheet bond = bonds.get(i);
            PricingResult res = valuations.get(i);
            BigDecimal identityDiff = res.dirtyPrice()
                    .subtract(res.cleanPrice())
                    .subtract(res.accruedInterest())
                    .abs();
            if (identityDiff.compareTo(new BigDecimal("1e-10")) > 0) {
                return false;
            }
            List<CashFlow> schedule = ScheduleGenerator.generate(bond);
            BigDecimal principalSum = schedule.stream()
                    .map(CashFlow::principalAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (principalSum.subtract(bond.faceValue()).abs().compareTo(new BigDecimal("1e-9")) > 0) {
                return false;
            }
        }
        PricingResult[] seq = batchRunner.priceBatchExact(bonds, tradeDate, curve, 1);
        PricingResult[] par = batchRunner.priceBatchExact(bonds, tradeDate, curve, threads);
        return Arrays.equals(seq, par);
    }

    private ElasticityReport buildElasticityReport(
            EvaluationPayload payload,
            List<PricingResult> valuations) {
        if (valuations.isEmpty()) {
            return null;
        }
        EvaluationPayload.ElasticitySpec spec = payload.elasticitySpec();
        PricingResult target = valuations.get(0);
        if (spec != null && spec.targetBondId() != null) {
            target = valuations.stream()
                    .filter(v -> v.bondId().equals(spec.targetBondId()))
                    .findFirst()
                    .orElse(target);
        }
        BigDecimal baseQty = spec != null && spec.baseQuantity() != null
                ? spec.baseQuantity()
                : new BigDecimal("100000000");
        BigDecimal paramEps = spec != null && spec.parametricElasticity() != null
                ? spec.parametricElasticity()
                : new BigDecimal("-1.85");
        BigDecimal targetIssuance = spec != null && spec.targetIssuanceQuantity() != null
                ? spec.targetIssuanceQuantity()
                : new BigDecimal("75000000");

        return elasticityEngine.analyze(
                target,
                baseQty,
                paramEps,
                targetIssuance,
                spec == null ? List.of() : spec.orderBook());
    }
}
