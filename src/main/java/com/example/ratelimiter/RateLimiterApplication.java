package com.example.ratelimiter;

import java.time.Duration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class RateLimiterApplication {
    public static void main(String[] args) {
        SpringApplication.run(RateLimiterApplication.class, args);
    }

    @Bean
    SlidingWindowRateLimiter rateLimiter() {
        return new SlidingWindowRateLimiter(3, Duration.ofSeconds(10), System::nanoTime);
    }
}
