# Problem 1 — High-Precision Bond Pricing Engine

> **Track:** Yubi Engineering Campus Challenge — Problem Statement 1  
> **Candidate:** Ayush Raj Verma  
> **Stack:** Java 21 (`--release 21`), Spring Boot 3.4.3 (Web + Actuator), Maven 3.9, Jackson 2.18.2, JUnit 5.11.4, jqwik 1.9.2, Docker  
> **Deadline:** Sunday, 5:00 PM IST (Hard Cutoff)

---

## 1. Overview

A deterministic, high-throughput **Bond Pricing & Fixed-Income Analytics Engine** designed for institutional bond valuation under bootstrapped market curves, complex term-sheet conventions, exact day-count fractions, irregular cash-flow schedules, and primary-issuance price elasticity of demand.

Runs in **Dual Mode**:
- **CLI / Batch Mode (Default):** Zero Tomcat/Spring startup overhead—processes evaluation payloads, runs 10,000-bond out-of-sample benchmarks, verifies runtime invariants, and writes `output/report.json` in seconds.
- **Server Mode (`--server`):** Boots **Spring Boot 3.4.3** on port `8080`, exposing REST APIs (`/api/v1/bonds/*`), Actuator health checks (`/actuator/health`), structured `@RestControllerAdvice` validation errors, and an interactive **Browser Workbench UI** (`http://localhost:8080/`).

### Key Capabilities
- **Market Data & Par-to-Zero Bootstrapping:** Self-consistent Par-to-Zero curve bootstrapping (`ParToZeroBootstrapper`), zero/discount curve ingestion, `LOG_LINEAR_DF` / `LINEAR_ZERO` / `MONOTONIC_CUBIC` interpolation with flat extrapolation, and continuous Z-spread discounting.
- **Day-Count Fraction (DCF) Engine:** `ACT/360`, `ACT/365F`, `ACT/ACT ISDA` (leap-year split), `ACT/ACT ICMA` (quasi-coupon sub-period splitting for long stubs), `30/360 US` (full NASD Feb EOM rules), and `30E/360`.
- **Complex Cash-Flow Schedules:** Backward/forward stub generation (`SHORT_FRONT`, `LONG_FRONT`, `SHORT_BACK`, `LONG_BACK`), End-of-Month (EOM) preservation, holiday calendars (`IN_MUMBAI`, `US_NY`, `TARGET`, `WEEKEND_ONLY`), business-day rolls, step-up coupons, amortizing principals, callable schedules, and ex-dividend negative accrued interest.
- **Dual-Path Pricing & Risk Core:**
  - **Authoritative Exact Path:** `BigDecimal` (`MathContext.DECIMAL128`, 34 digits, `HALF_EVEN`) + Street-Convention hybrid Newton-Raphson/Bisection `YtmSolver` + `YieldToWorst` + Macaulay/Modified Duration, DV01, and Convexity.
  - **High-Throughput Fast Path:** Zero-BigDecimal-loop primitive evaluation cross-checked for exact parity ($\Delta \le 1.137 \times 10^{-13}\%$ par).
- **Price Elasticity of Demand Engine:** Point/arc elasticity, yield-price elasticity duality ($\varepsilon_y$), issuer proceeds sensitivity, and institutional order-book clearing price & oversubscription analytics.

---

## 2. Repository Structure

Conforms verbatim to the Yubi Engineering Campus Challenge repository schema:

```text
YUBI/
├── README.md                              # Architectural flow & one-command execution instructions
├── SUBMISSION.md                          # 8-section technical write-up (<= 800 words + AI Audit Log)
├── Dockerfile                             # Pinned multi-stage build & runtime definition
├── Makefile                               # `make test`, `make run`, `make server`, `make docker-run`
├── pom.xml                                # Pinned dependencies; maps src/ and tests/ directly
├── data/
│   └── sample-evaluation.json             # Sample par curve, 6 diverse bonds & institutional order book
├── src/
│   ├── com/yubi/pricer/
│   │   ├── BondPricerApplication.java     # Dual-mode launcher (CLI default / --server Spring Boot)
│   │   ├── api/                           # BondPricingService, BondPricingController, ApiExceptionHandler
│   │   ├── model/                         # MathPrecision, BondTermSheet, CashFlow, Frequency, StubType
│   │   ├── calendar/                      # BusinessCalendar, BusinessDayConvention
│   │   ├── daycount/                      # DayCountConvention (6 conventions + ICMA stub splitting)
│   │   ├── schedule/                      # ScheduleGenerator
│   │   ├── curve/                         # YieldCurve, ParToZeroBootstrapper, InterpolationMethod
│   │   ├── engine/                        # BondPricingEngine, YtmSolver, PricingResult, FastPricingResult
│   │   ├── elasticity/                    # PriceElasticityEngine, DemandBid, ElasticityReport
│   │   ├── batch/                         # BatchPricingRunner, BenchmarkTelemetry
│   │   ├── io/                            # EvaluationPayload, EvaluationJsonCodec, SyntheticBondGenerator
│   │   └── cli/                           # BondPricerCli
│   └── resources/
│       ├── application.properties         # Spring Boot & Actuator configuration
│       └── static/index.html              # Interactive Bond Pricing & Elasticity Browser UI
└── tests/com/yubi/pricer/
    ├── unit/                              # DayCountAndScheduleTest, CurveAndElasticityTest
    ├── edge/                              # AdversarialEdgeCasesTest
    ├── invariants/                        # BondPricingInvariantsTest (JUnit 5 + jqwik properties)
    └── integration/                       # BondPricingApiIntegrationTest (Spring Boot MockMvc)
```

---

## 3. One-Command Execution Routine

### Option A: Build, Test & Run CLI Evaluation Locally (< 90 seconds)
```bash
mvn clean package -B && java -jar target/bond-pricing-engine.jar --input data/sample-evaluation.json --benchmark-count 5000 --threads 4
```
*(In PowerShell: `mvn clean package -B; if ($LASTEXITCODE -eq 0) { java -jar target/bond-pricing-engine.jar --input data/sample-evaluation.json --benchmark-count 5000 --threads 4 }`)*

### Option B: Launch Spring Boot REST API & Browser UI (`http://localhost:8080/`)
```bash
java -jar target/bond-pricing-engine.jar --server
```
Endpoints exposed in server mode:
- `GET /` — Interactive Bond Pricing & Elasticity Workbench UI
- `GET /actuator/health` — Spring Boot Actuator health check
- `GET /api/v1/bonds/sample` — Sample evaluation JSON payload
- `POST /api/v1/bonds/evaluate` — Price bonds, verify invariants & compute demand elasticity
- `POST /api/v1/bonds/batch?threads=4` — Multi-threaded batch pricing
- `POST /api/v1/bonds/benchmark?count=10000&threads=4` — Live out-of-sample throughput benchmark

### Option C: Isolated Docker Container (< 3 minutes)
```bash
# Default CLI evaluation & benchmark
docker build -t yubi-bond-pricer . && docker run --rm yubi-bond-pricer

# Or run REST API + Web UI on port 8080
docker run --rm -p 8080:8080 yubi-bond-pricer --server
```

### Run All Automated Unit, Edge-Case, Invariant & Integration Tests
```bash
mvn test -B
```

---

## 4. Verified Test & Benchmark Results

Measured on Windows 11 (`Java 25.0.1` compiling `--release 21`, `Maven 3.9.15`, `Spring Boot 3.4.3`, `4 threads`, `2,000` warmup + `5,000` out-of-sample synthetic bonds):
- **Automated Test Suite (`mvn test -B`):** `21/21` tests passed (`0` failures, `0` errors, `0` skipped) across unit, adversarial edge-case, `250` `jqwik` property trials, `1,000`-bond parallel determinism, and `MockMvc` REST integration suites.
- **Live Server Smoke Test (`--server`):** `/actuator/health` returned `UP`, `/` returned `200`, and `POST /api/v1/bonds/evaluate` returned `6` valuations, `invariantsPassed=true`, `clearingPricePct=100.35`.
- **Exact `DECIMAL128` Batch (`5,000` bonds):** `4,759.28 ms` | `1,051 bonds/sec` | `P50 = 2,471.90 us`, `P95 = 12,876.30 us`, `P99 = 18,536.40 us`.
- **Fast Primitive Path (`5,000` bonds):** `42.11 ms` | `118,748 bonds/sec` | `P50 = 10.10 us`, `P95 = 145.40 us`, `P99 = 213.30 us` (`113.03x` speedup, max price delta `1.137e-13 %` par).
- **Linux Docker Container (`docker build` + `docker run --rm yubi-bond-pricer`):** In-container build & 21 tests completed in `28.08 s`; `5,000`-bond benchmark ran at `1,043 bonds/sec` (exact) and `98,731 bonds/sec` (fast, `94.69x` speedup, max delta `1.137e-13 %` par).
