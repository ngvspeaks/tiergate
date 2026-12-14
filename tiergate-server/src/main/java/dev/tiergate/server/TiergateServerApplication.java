package dev.tiergate.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * REST layer over tiergate-core. Routing, validation, policy and costing all live in the
 * core; this module only exposes them over HTTP.
 */
@SpringBootApplication
public class TiergateServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(TiergateServerApplication.class, args);
    }
}
