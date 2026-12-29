package com.banking.config;

import com.banking.service.JwtService;
import com.banking.service.MetricsService;
import com.banking.systemdesign.ratelimiter.SimpleRateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class RateLimitFilterTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final RateLimitFilter filter = new RateLimitFilter(new SimpleRateLimiter(1, 60_000),
            new MetricsService(), mock(JwtService.class), mapper);

    @Test
    void typeaheadHasAnIndependentBudgetAndReportsItsOwnRetryTime() throws Exception {
        String path = "/api/customers/1/autocomplete/beneficiaries";
        assertThat(request("OPTIONS", path).getStatus()).isEqualTo(200);
        assertThat(request("GET", path).getStatus()).isEqualTo(200);
        var blocked = request("GET", path);
        assertThat(blocked.getStatus()).isEqualTo(429);
        long retry = mapper.readTree(blocked.getContentAsString()).get("retryAfter").asLong();
        assertThat(retry).isBetween(1L, 60L);
        assertThat(blocked.getHeader("Retry-After")).isEqualTo(String.valueOf(retry));
        assertThat(request("GET", "/api/customers/1/beneficiaries").getStatus()).isEqualTo(200);
        assertThat(request("GET", "/api/health").getStatus()).isEqualTo(200);
    }

    private MockHttpServletResponse request(String method, String path) throws Exception {
        var response = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest(method, path), response, new MockFilterChain());
        return response;
    }
}
