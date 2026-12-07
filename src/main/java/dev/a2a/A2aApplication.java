package dev.a2a;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Entry point for the A2A Spring Boot API service.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class A2aApplication {

    public static void main(String[] args) {
        SpringApplication.run(A2aApplication.class, args);
    }
}
