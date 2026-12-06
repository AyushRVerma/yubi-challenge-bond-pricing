package com.yubi.pricer.api;

import com.yubi.pricer.batch.BenchmarkTelemetry;
import com.yubi.pricer.curve.YieldCurve;
import com.yubi.pricer.io.EvaluationJsonCodec;
import com.yubi.pricer.io.EvaluationPayload;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Path;

/**
 * REST API controller exposing bond valuation, multi-threaded batch pricing,
 * demand elasticity analytics, and live benchmark execution.
 */
@RestController
@RequestMapping("/api/v1/bonds")
public class BondPricingController {

    private static final Path DEFAULT_SAMPLE = Path.of("data/sample-evaluation.json");
    private final BondPricingService pricingService;

    public BondPricingController(BondPricingService pricingService) {
        this.pricingService = pricingService;
    }

    @GetMapping("/sample")
    public EvaluationPayload samplePayload() throws IOException {
        return EvaluationJsonCodec.readPayload(DEFAULT_SAMPLE);
    }

    @PostMapping("/evaluate")
    public BondPricingService.EvaluationOutcome evaluate(@RequestBody EvaluationPayload payload) {
        return pricingService.evaluate(payload);
    }

    @PostMapping("/batch")
    public BondPricingService.BatchOutcome batch(
            @RequestBody EvaluationPayload payload,
            @RequestParam(defaultValue = "4") int threads) {
        return pricingService.priceBatch(payload, threads);
    }

    @PostMapping("/benchmark")
    public BenchmarkTelemetry benchmark(
            @RequestBody(required = false) EvaluationPayload payload,
            @RequestParam(defaultValue = "10000") int count,
            @RequestParam(defaultValue = "4") int threads) throws IOException {
        EvaluationPayload effective = payload != null
                ? payload
                : EvaluationJsonCodec.readPayload(DEFAULT_SAMPLE);
        YieldCurve curve = pricingService.buildCurve(effective);
        return pricingService.runSyntheticBenchmark(effective.tradeDate(), curve, count, threads);
    }
}
