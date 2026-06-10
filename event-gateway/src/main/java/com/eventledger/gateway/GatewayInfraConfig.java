package com.eventledger.gateway;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Measurement;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Configuration
@EnableConfigurationProperties({AccountServiceProperties.class, GatewayRateLimitProperties.class})
public class GatewayInfraConfig {

    @Bean
    TraceFilter traceFilter() {
        return new TraceFilter();
    }

    @Bean
    RestClient accountServiceRestClient(RestClient.Builder builder, AccountServiceProperties properties) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout((int) properties.connectTimeout().toMillis());
        requestFactory.setReadTimeout((int) properties.readTimeout().toMillis());

        return builder
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .requestInterceptor((request, body, execution) -> {
                    String traceId = MDC.get(TraceFilter.TRACE_ID_MDC_KEY);
                    if (traceId != null && !traceId.isBlank()) {
                        request.getHeaders().set(TraceFilter.TRACE_ID_HEADER, traceId);
                    }
                    return execution.execute(request, body);
                })
                .build();
    }

    @Bean
    Retry accountServiceRetry(AccountServiceProperties properties) {
        RetryConfig config = RetryConfig.custom()
                .maxAttempts(properties.retryAttempts())
                .intervalFunction(IntervalFunction.ofExponentialBackoff(properties.retryBackoff().toMillis(), 2.0))
                .retryExceptions(org.springframework.web.client.ResourceAccessException.class,
                        org.springframework.web.client.HttpServerErrorException.class)
                .failAfterMaxAttempts(true)
                .build();
        return Retry.of("accountService", config);
    }

    @Bean
    GatewayRateLimiter gatewayRateLimiter(GatewayRateLimitProperties properties, MeterRegistry meterRegistry) {
        return new GatewayRateLimiter(properties, meterRegistry);
    }

    @Bean
    HandlerInterceptor gatewayRateLimitInterceptor(GatewayRateLimiter gatewayRateLimiter) {
        return new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                gatewayRateLimiter.acquirePermission(request.getRemoteAddr());
                return true;
            }
        };
    }

    @Bean
    WebMvcConfigurer gatewayWebMvcConfigurer(HandlerInterceptor gatewayRateLimitInterceptor) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(gatewayRateLimitInterceptor)
                        .addPathPatterns("/**")
                        .excludePathPatterns("/health", "/actuator/**");
            }
        };
    }
}

@ConfigurationProperties(prefix = "account.service")
record AccountServiceProperties(
        String baseUrl,
        Duration connectTimeout,
        Duration readTimeout,
        int retryAttempts,
        Duration retryBackoff
) {
}

@ConfigurationProperties(prefix = "gateway.rate-limit")
record GatewayRateLimitProperties(
        boolean enabled,
        int requestsPerWindow,
        Duration window
) {
}

class GatewayRateLimiter {
    private final GatewayRateLimitProperties properties;
    private final Counter rejectedCounter;
    private final ConcurrentHashMap<String, WindowCounter> counters = new ConcurrentHashMap<>();

    GatewayRateLimiter(GatewayRateLimitProperties properties, MeterRegistry meterRegistry) {
        this.properties = properties;
        this.rejectedCounter = Counter.builder("gateway.rate_limit.rejected")
                .description("Requests rejected by the gateway rate limiter")
                .register(meterRegistry);
    }

    void acquirePermission(String clientKey) {
        if (!properties.enabled()) {
            return;
        }

        Instant now = Instant.now();
        String effectiveClientKey = clientKey == null || clientKey.isBlank() ? "unknown" : clientKey;
        WindowCounter counter = counters.compute(effectiveClientKey, (key, existing) -> {
            if (existing == null || now.isAfter(existing.windowStart().plus(properties.window()))) {
                return new WindowCounter(now, new AtomicInteger(1));
            }
            existing.requestCount().incrementAndGet();
            return existing;
        });

        if (counter.requestCount().get() > properties.requestsPerWindow()) {
            rejectedCounter.increment();
            throw new RateLimitExceededException();
        }
    }

    private record WindowCounter(Instant windowStart, AtomicInteger requestCount) {
    }
}

class TraceFilter extends OncePerRequestFilter {
    static final String TRACE_ID_HEADER = "X-Trace-Id";
    static final String TRACE_ID_MDC_KEY = "traceId";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String traceId = request.getHeader(TRACE_ID_HEADER);
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString();
        }

        MDC.put(TRACE_ID_MDC_KEY, traceId);
        response.setHeader(TRACE_ID_HEADER, traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.clear();
        }
    }
}

@RestController
class HealthController {
    private final JdbcTemplate jdbcTemplate;
    private final MeterRegistry meterRegistry;

    HealthController(JdbcTemplate jdbcTemplate, MeterRegistry meterRegistry) {
        this.jdbcTemplate = jdbcTemplate;
        this.meterRegistry = meterRegistry;
    }

    @GetMapping("/health")
    Map<String, Object> health() {
        Integer check = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
        return Map.of(
                "service", "event-gateway",
                "status", "UP",
                "database", check != null && check == 1 ? "UP" : "DOWN",
                "timestamp", Instant.now().toString()
        );
    }

    @GetMapping(value = "/actuator/prometheus", produces = MediaType.TEXT_PLAIN_VALUE)
    String prometheus() {
        return PrometheusScrapeRenderer.render(meterRegistry);
    }
}

final class PrometheusScrapeRenderer {
    private PrometheusScrapeRenderer() {
    }

    static String render(MeterRegistry meterRegistry) {
        StringBuilder output = new StringBuilder();

        meterRegistry.getMeters().stream()
                .sorted(Comparator.comparing(meter -> meter.getId().getName()))
                .forEach(meter -> appendMeter(output, meter));

        return output.toString();
    }

    private static void appendMeter(StringBuilder output, Meter meter) {
        for (Measurement measurement : meter.measure()) {
            String metricName = metricName(meter.getId(), measurement);
            output.append("# TYPE ").append(metricName).append(' ')
                    .append(prometheusType(meter.getId().getType()))
                    .append('\n');
            output.append(metricName);
            appendTags(output, meter.getId());
            output.append(' ').append(measurement.getValue()).append('\n');
        }
    }

    private static String metricName(Meter.Id id, Measurement measurement) {
        StringBuilder metricName = new StringBuilder(sanitize(id.getName()));
        if (id.getBaseUnit() != null && !id.getBaseUnit().isBlank()) {
            String unit = sanitize(id.getBaseUnit());
            if (!metricName.toString().endsWith("_" + unit)) {
                metricName.append('_').append(unit);
            }
        }

        String statistic = measurement.getStatistic().name().toLowerCase(Locale.ROOT);
        if (!"value".equals(statistic)) {
            metricName.append('_').append(statistic);
        }

        return metricName.toString();
    }

    private static void appendTags(StringBuilder output, Meter.Id id) {
        if (id.getTags().isEmpty()) {
            return;
        }

        output.append('{');
        for (int index = 0; index < id.getTags().size(); index++) {
            if (index > 0) {
                output.append(',');
            }
            output.append(sanitize(id.getTags().get(index).getKey()))
                    .append("=\"")
                    .append(id.getTags().get(index).getValue().replace("\\", "\\\\").replace("\"", "\\\""))
                    .append('"');
        }
        output.append('}');
    }

    private static String prometheusType(Meter.Type type) {
        return switch (type) {
            case COUNTER -> "counter";
            case TIMER, LONG_TASK_TIMER, DISTRIBUTION_SUMMARY -> "summary";
            default -> "gauge";
        };
    }

    private static String sanitize(String value) {
        return value.replace('.', '_').replace('-', '_');
    }
}
