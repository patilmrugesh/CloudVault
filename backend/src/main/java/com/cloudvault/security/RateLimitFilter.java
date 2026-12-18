package com.cloudvault.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class RateLimitFilter extends OncePerRequestFilter {

    @Value("${app.rate-limit.enabled:true}")
    private boolean enabled;

    @Value("${app.rate-limit.auth-per-minute:30}")
    private int authPerMinute;

    @Value("${app.rate-limit.ai-per-minute:20}")
    private int aiPerMinute;

    private static final class WindowCounter {
        final AtomicLong windowStartMs = new AtomicLong(System.currentTimeMillis());
        final AtomicInteger count = new AtomicInteger(0);
    }

    private final ConcurrentHashMap<String, WindowCounter> counters = new ConcurrentHashMap<>();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (!enabled) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = request.getServletPath();
        int limit = -1;
        String bucket = null;

        if (path.startsWith("/api/auth/")) {
            limit = authPerMinute;
            bucket = "auth";
        } else if (path.startsWith("/api/ai/") || path.startsWith("/api/rag/")) {
            limit = aiPerMinute;
            bucket = "ai";
        }

        if (limit > 0 && bucket != null) {
            String clientIp = extractClientIp(request);
            String key = bucket + ":" + clientIp;
            if (!tryAcquire(key, limit)) {
                response.setStatus(429);
                response.setContentType("application/json");
                response.getWriter().write("{\"error\":\"Too many requests. Please retry shortly.\"}");
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    private boolean tryAcquire(String key, int limit) {
        long now = System.currentTimeMillis();
        WindowCounter counter = counters.computeIfAbsent(key, k -> new WindowCounter());
        long start = counter.windowStartMs.get();
        if (now - start >= 60_000L) {
            if (counter.windowStartMs.compareAndSet(start, now)) {
                counter.count.set(0);
            }
        }
        return counter.count.incrementAndGet() <= limit;
    }

    private String extractClientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
