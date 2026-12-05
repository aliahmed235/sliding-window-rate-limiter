package com.example.ratelimiter;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class DemoController {
    private final SlidingWindowRateLimiter limiter;

    public DemoController(SlidingWindowRateLimiter limiter) {
        this.limiter = limiter;
    }

    @GetMapping("/api/demo")
    public Map<String, String> demo() {
        return Map.of("message", "Request allowed");
    }

    @GetMapping("/api/demo/requests")
    public SlidingWindowRateLimiter.WindowSnapshot recordedRequests(@RequestHeader("X-Client-Id") String clientId) {
        if (clientId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Send an X-Client-Id header");
        }
        return limiter.inspect(clientId.strip());
    }
}
