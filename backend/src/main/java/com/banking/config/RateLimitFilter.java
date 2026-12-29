package com.banking.config;

import com.banking.service.JwtService;
import com.banking.service.MetricsService;
import com.banking.systemdesign.ratelimiter.RateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitFilter extends OncePerRequestFilter {
    private final RateLimiter rateLimiter;
    private final MetricsService metricsService;
    private final JwtService jwtService;
    private final ObjectMapper mapper;

    public RateLimitFilter(RateLimiter rateLimiter, MetricsService metricsService,
                           JwtService jwtService, ObjectMapper mapper) {
        this.rateLimiter = rateLimiter;
        this.metricsService = metricsService;
        this.jwtService = jwtService;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws IOException, ServletException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String category = categoryOf(path);
        if (category == null || "OPTIONS".equalsIgnoreCase(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }

        var decision = rateLimiter.acquire(category, identity(request, category));
        if (decision.allowed()) {
            chain.doFilter(request, response);
            return;
        }

        metricsService.recordRateLimitRejection();
        long seconds = decision.retryAfterSeconds();
        response.setStatus(429);
        response.setContentType("application/json");
        response.setHeader("Retry-After", Long.toString(seconds));
        mapper.writeValue(response.getWriter(), Map.of(
                "timestamp", Instant.now().toString(),
                "status", 429,
                "error", "Too many requests. Please try again later.",
                "retryAfter", seconds));
    }

    private String categoryOf(String path) {
        if (!path.startsWith("/api/")) return null;
        if (path.startsWith("/api/customers/login") || path.startsWith("/api/customers/register")
                || path.startsWith("/api/admin/login")) return "auth";
        if (path.startsWith("/api/transfers")) return "transfer";
        if (path.startsWith("/api/bills/pay")) return "bills";
        if (path.contains("/verify-mpin") || path.contains("/set-mpin")) return "mpin";
        // Match before /beneficiaries so typeahead never drains the saved-payee quota.
        if (path.contains("/autocomplete")) return "autocomplete";
        if (path.contains("/transactions")) return "txns";
        if (path.contains("/beneficiaries")) return "bene";
        return null;
    }

    private String identity(HttpServletRequest request, String category) {
        String header = request.getHeader("Authorization");
        if (!"auth".equals(category) && header != null && header.startsWith("Bearer ")) {
            try {
                Long id = jwtService.extractCustomerId(header.substring(7).trim());
                if (id != null) return "customer:" + id;
            } catch (RuntimeException ignored) {
                // Authentication is enforced by MVC. Never trust a customer ID from the URL.
            }
        }
        return "ip:" + request.getRemoteAddr();
    }
}
