package com.yubi.pricer;

import com.yubi.pricer.cli.BondPricerCli;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.Arrays;

/**
 * Dual-mode entrypoint:
 * - Default (no --server): executes fast CLI valuation, invariant checks & benchmark without Tomcat startup.
 * - Server mode (--server): boots Spring Boot REST API, Actuator health endpoints & interactive web UI.
 */
@SpringBootApplication
public class BondPricerApplication {

    public static void main(String[] args) throws Exception {
        boolean serverMode = Arrays.stream(args).anyMatch("--server"::equalsIgnoreCase)
                || "true".equalsIgnoreCase(System.getenv("YUBI_SERVER_MODE"));
        if (serverMode) {
            String[] springArgs = Arrays.stream(args)
                    .filter(a -> !"--server".equalsIgnoreCase(a))
                    .toArray(String[]::new);
            SpringApplication.run(BondPricerApplication.class, springArgs);
        } else {
            BondPricerCli.main(args);
        }
    }
}
