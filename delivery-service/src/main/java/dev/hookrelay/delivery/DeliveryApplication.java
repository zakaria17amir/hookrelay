package dev.hookrelay.delivery;

import dev.hookrelay.delivery.domain.RetryPolicy;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Entry point of the delivery service.
 */
@SpringBootApplication
@EnableConfigurationProperties(RetryPolicy.class)
@EnableScheduling
public class DeliveryApplication {

    /**
     * Starts the service.
     *
     * @param args command-line arguments
     */
    public static void main(String[] args) {
        SpringApplication.run(DeliveryApplication.class, args);
    }
}
