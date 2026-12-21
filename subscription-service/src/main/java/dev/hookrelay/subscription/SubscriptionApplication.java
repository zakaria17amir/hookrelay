package dev.hookrelay.subscription;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point of the subscription service.
 */
@SpringBootApplication
public class SubscriptionApplication {

    /**
     * Starts the service.
     *
     * @param args command-line arguments
     */
    public static void main(String[] args) {
        SpringApplication.run(SubscriptionApplication.class, args);
    }
}
