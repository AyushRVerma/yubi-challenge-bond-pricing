**Submission Header:** Problem 1 – High-Precision Bond Pricing Engine  
**Candidate Name:** Ayush Raj Verma  
**Institution & Roll Identifier:** VIT Bhopal University | 23BCE10914  
**GitHub Repository Link:** https://github.com/AyushRVerma/yubi-challenge-bond-pricing  
**Target Commit Hash:** 87facd10aa85dd4decb315a463c7723d8a7622fe (frozen code commit; docs SHA at HEAD)

## 1. Problem Definition
Institutional debt platforms require deterministic, audit-grade bond valuation across heterogeneous market curves, day-count rules, irregular coupon schedules, and issuance demand curves. Standard floating-point (`double`) arithmetic introduces rounding drift across multi-year accruals, while naive schedule builders fail on long stubs, amortizing notionals, callable exercises, and ex-dividend settlements.

## 2. Solution Approach with Usecase
From a user or automated evaluator perspective:
1. Supply a JSON payload with benchmark par quotes (or zero rates), bond term sheets, and primary order-book demand bids.
2. Run CLI mode (`docker run`) for fast end-to-end valuation, elasticity, invariant self-checks, and `output/report.json`, **or** pass `--server` to launch the Spring Boot 3.4.3 REST API (`/api/v1/bonds/*`, `/actuator/health`) and browser workbench (`http://localhost:8080/`).

**Key Decision Trade-Off:** Built a **Dual-Mode** launcher (`BondPricerApplication`) sharing one core `BondPricingService` so CLI/Docker evaluation skips Tomcat startup while `--server` provides full REST microservices and integration testability.

## 3. User Interface Design
Provides both a deterministic CLI (`BondPricerCli`) outputting formatted stdout tables + JSON, REST endpoints (`/evaluate`, `/batch`, `/benchmark`, `/actuator/health`) with `@RestControllerAdvice` 400 error responses, and a static HTML/JS workbench (`index.html`) for interactive portfolio pricing and demand-shock inspection.

## 4. System Architecture & Technical Approach
- **Bootstrapping & Curves:** `ParToZeroBootstrapper` solves each benchmark vertex self-consistently via 1D bisection under `LOG_LINEAR_DF`, `LINEAR_ZERO`, or `MONOTONIC_CUBIC` (Fritsch-Carlson) interpolation, preserving $DF(t)>0$ and supporting Z-spread discounting $DF(t)e^{-zt}$.
- **Conventions & Schedules:** Implements `ACT/360`, `ACT/365F`, `ACT/ACT ISDA` (leap-year split), `ACT/ACT ICMA` (quasi-coupon sub-period splitting for long stubs), `30/360 US` (Feb EOM rules), and `30E/360`, plus EOM preservation, holiday calendars, step-up coupons, amortizing principals, and ex-dividend negative accruals.
- **Valuation & Solver:** Street-Convention $(1+y/f)^{-(w+k)}$ inside `YtmSolver` (Newton-Raphson + bisection fallback), `YieldToWorst` over call dates, and Duration/DV01/Convexity.
- **Price Elasticity:** `PriceElasticityEngine` computes point/arc elasticity, yield duality $\varepsilon_y = -\varepsilon_d D_{\text{Mod}} y$, proceeds sensitivity $Q(1+\varepsilon_d)$, and order-book clearing prices across $\pm 5\text{ to }\pm 50\text{ bps}$ shocks.
- **Concurrency:** Immutable records enable lock-free partitioned batch execution writing to disjoint array slots.

## 5. Invariants, Concurrency & Edge Conditions
Verified across **21/21 automated tests** (JUnit 5, `250` `jqwik` property trials, `MockMvc` integration tests):
- **Accounting Identity:** $|P_{\text{dirty}} - P_{\text{clean}} - AI| < 10^{-10}$.
- **Round-Trip Parity:** Solved YTM, Z-spread, and par-bootstrapped quotes reprice within $10^{-9}$.
- **Schedule Conservation:** Amortizing principals sum identically to face notional; payment dates remain monotonic.
- **Bit-Exact Concurrency:** 1-thread vs. 8-thread pricing over 1,000 bonds yields identical `PricingResult` records.
- **Edge Cases:** Negative yields (`-1.5%`), ex-dividend negative AI, 9-month long ICMA stubs, 100-year maturities, leap-year splits, and HTTP 400 validation checks.

## 6. Empirical Benchmarks & Performance Metrics
**Environment:** Windows 11, JDK 25.0.1 (`--release 21`), Maven 3.9.15, Spring Boot 3.4.3, 4 threads, 2,000 JIT warmup iterations, 5,000 synthetic bonds (`seed=42`).
- **Exact `DECIMAL128`:** `4,759.28 ms` | `1,051 bonds/sec` | `P50 = 2,471.90 us`, `P95 = 12,876.30 us`, `P99 = 18,536.40 us`.
- **Fast Primitive Path:** `42.11 ms` | `118,748 bonds/sec` | `P50 = 10.10 us`, `P95 = 145.40 us`, `P99 = 213.30 us` (`113.03x` speedup, max delta `1.137e-13 %` par).
- **Linux Docker (`eclipse-temurin:21.0.5_11-jre-alpine`):** `4,635.14 ms` (`1,079 bonds/sec`) exact vs. `38.57 ms` (`129,651 bonds/sec`) fast (`120.19x` speedup).

## 7. Trade-Off Analysis & Scalability Limits
- **Trade-Off:** `BigDecimal` eliminates IEEE-754 drift at the cost of heap allocation; pre-computing geometric discount step `1/(1+y/f)` outside cash-flow loops cut a 2,000-bond batch run from `78.3 s` to `8.1 s`, while the primitive path achieves ~10-microsecond P50 latency.
- **10× Bottlenecks & Remediation:** At 10× volume (100k+ bonds/stream), `BigDecimal` allocations pressure G1GC and repeated schedule generation wastes CPU. Remediation: memoize immutable `CashFlow` schedules by `(termSheetHash, settlementDate)`, use scaled fixed-point `long` ($10^{-10}$ units) for zero-allocation exact math, and shard streams by curve ID.

## 8. AI Assistance Audit Log (Mandatory)
- **Tools Used:** Antigravity (Gemini 4 Hydrogen).
- **Diagnosed Flaws & Fixes:** (1) Initial `ParToZeroBootstrapper` solved $T_k$ against a partial curve ending at $T_{k-1}$; intermediate coupons hit flat extrapolation, repricing `2.0Y` par quotes at `99.9910` instead of `100.0000`. Refactored to solve $r(T_k)$ self-consistently inside a candidate curve containing $(T_k, r_k)$. (2) `computeYieldToWorst` fell through coupon-date calls into the next period, delaying call principal by 0.5 years (`YTW=5.21%` vs. true `6.71%`); fixed coupon-date vs. mid-period exponent alignment.
