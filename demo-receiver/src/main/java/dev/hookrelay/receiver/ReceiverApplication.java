package dev.hookrelay.receiver;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point of the demo receiver.
 */
@SpringBootApplication
public class ReceiverApplication {

    /**
     * Starts the receiver.
     *
     * @param args command-line arguments
     */
    public static void main(String[] args) {
        SpringApplication.run(ReceiverApplication.class, args);
    }
}
