package com.eventledger.account.infra;

import io.micrometer.core.instrument.Measurement;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Comparator;
import java.util.Locale;
import java.util.Map;

@RestController
public class HealthController {

    private final JdbcTemplate jdbcTemplate;
    private final MeterRegistry meterRegistry;

    public HealthController(JdbcTemplate jdbcTemplate, MeterRegistry meterRegistry) {
        this.jdbcTemplate = jdbcTemplate;
        this.meterRegistry = meterRegistry;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        Integer check = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
        return Map.of(
                "service", "account-service",
                "status", "UP",
                "database", check != null && check == 1 ? "UP" : "DOWN",
                "timestamp", Instant.now().toString()
        );
    }

    @GetMapping(value = "/actuator/prometheus", produces = MediaType.TEXT_PLAIN_VALUE)
    public String prometheus() {
        StringBuilder output = new StringBuilder();
        meterRegistry.getMeters().stream()
                .sorted(Comparator.comparing(meter -> meter.getId().getName()))
                .forEach(meter -> appendMeter(output, meter));
        return output.toString();
    }

    private void appendMeter(StringBuilder output, Meter meter) {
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

    private String metricName(Meter.Id id, Measurement measurement) {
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

    private void appendTags(StringBuilder output, Meter.Id id) {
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

    private String prometheusType(Meter.Type type) {
        return switch (type) {
            case COUNTER -> "counter";
            case TIMER, LONG_TASK_TIMER, DISTRIBUTION_SUMMARY -> "summary";
            default -> "gauge";
        };
    }

    private String sanitize(String value) {
        return value.replace('.', '_').replace('-', '_');
    }
}
