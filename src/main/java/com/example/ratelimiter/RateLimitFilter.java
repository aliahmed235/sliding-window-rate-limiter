package com.example.ratelimiter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class RateLimitFilter extends OncePerRequestFilter {
    private final SlidingWindowRateLimiter limiter;

    public RateLimitFilter(SlidingWindowRateLimiter limiter) {
        this.limiter = limiter;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"/api/demo".equals(request.getServletPath());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String clientId = request.getHeader("X-Client-Id");
        if (clientId == null || clientId.isBlank()) {
            response.sendError(HttpStatus.BAD_REQUEST.value(), "Send an X-Client-Id header");
            return;
        }
        if (!limiter.tryAcquire(clientId.strip())) {
            response.sendError(HttpStatus.TOO_MANY_REQUESTS.value(), "Client quota exhausted");
            return;
        }
        chain.doFilter(request, response);
    }
}
