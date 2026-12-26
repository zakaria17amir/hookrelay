package dev.hookrelay.delivery;

import dev.hookrelay.delivery.domain.RetryPolicy;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * Entry point of the delivery service.
 */
@SpringBootApplication
@EnableConfigurationProperties(RetryPolicy.class)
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
