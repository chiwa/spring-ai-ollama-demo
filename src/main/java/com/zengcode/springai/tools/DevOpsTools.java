package com.zengcode.springai.tools;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * Java methods exposed to the local Ollama model via Spring AI @Tool annotations.
 * Instantiated per agent request to cleanly capture which tools the LLM chose to invoke.
 *
 * <p>Note: {@link #getCurrentBangkokTime()} reads the live system clock and
 * {@link #calculateSlaDowntime(double)} computes exact SLA math, whereas
 * {@link #checkServiceHealth(String)} and {@link #lookupOrderStatus(String)} return
 * hardcoded in-memory mock data for self-contained offline demonstration.
 */
public class DevOpsTools {

    private static final Logger log = LoggerFactory.getLogger(DevOpsTools.class);
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z");

    private static final Map<String, ServiceHealth> SERVICES = Map.of(
            "payment-service", new ServiceHealth("payment-service", "UP", 42, "v2.14.0", "2 pods healthy on EKS"),
            "order-service", new ServiceHealth("order-service", "UP", 28, "v3.4.1", "4 pods healthy, Kafka consumer lag 0"),
            "auth-service", new ServiceHealth("auth-service", "DEGRADED", 315, "v1.9.2", "Elevated OAuth2 token latency on Redis cluster"),
            "kafka-broker", new ServiceHealth("kafka-broker", "UP", 6, "3.8.0", "3/3 brokers online, all ISR synced")
    );

    private static final Map<String, OrderRecord> ORDERS = Map.of(
            "ORD-1001", new OrderRecord("ORD-1001", "COMPLETED", 2490.00, "THB", "Delivered via Express Courier"),
            "ORD-1002", new OrderRecord("ORD-1002", "PROCESSING", 12500.00, "THB", "Awaiting payment settlement callback"),
            "ORD-1003", new OrderRecord("ORD-1003", "CANCELLED", 890.00, "THB", "Cancelled by customer before dispatch")
    );

    private final List<String> invokedTools = new CopyOnWriteArrayList<>();

    public List<String> getInvokedTools() {
        return List.copyOf(invokedTools);
    }

    @Tool(description = "Get the current live date and time in Bangkok (Asia/Bangkok, ICT UTC+7).")
    public String getCurrentBangkokTime() {
        String now = ZonedDateTime.now(ZoneId.of("Asia/Bangkok")).format(FORMATTER);
        record("getCurrentBangkokTime() -> " + now);
        return now;
    }

    @Tool(description = "Check simulated (mock) health status, p95 latency, version, and notes of a demo backend microservice. Known mock services: payment-service, order-service, auth-service, kafka-broker.")
    public ServiceHealth checkServiceHealth(
            @ToolParam(description = "Microservice name, e.g. payment-service, order-service, auth-service, or kafka-broker")
            String serviceName
    ) {
        String normalized = serviceName == null ? "" : serviceName.trim().toLowerCase(Locale.ROOT);
        ServiceHealth result = SERVICES.getOrDefault(
                normalized,
                new ServiceHealth(normalized, "UNKNOWN", -1, "n/a", "Service not found. Available: " + String.join(", ", SERVICES.keySet()))
        );
        record("checkServiceHealth(" + normalized + ") -> " + result.status() + " (" + result.p95LatencyMs() + "ms) [mock]");
        return result;
    }

    @Tool(description = "Look up a simulated (mock) e-commerce order status by order ID (e.g. ORD-1001, ORD-1002, ORD-1003).")
    public OrderRecord lookupOrderStatus(
            @ToolParam(description = "Order ID such as ORD-1001, ORD-1002, or ORD-1003")
            String orderId
    ) {
        String normalized = orderId == null ? "" : orderId.trim().toUpperCase(Locale.ROOT);
        OrderRecord result = ORDERS.getOrDefault(
                normalized,
                new OrderRecord(normalized, "NOT_FOUND", 0.0, "THB", "No order matched ID " + normalized)
        );
        record("lookupOrderStatus(" + normalized + ") -> " + result.status() + " [mock]");
        return result;
    }

    @Tool(description = "Calculate allowed monthly and yearly downtime minutes for a given SLA availability percentage (e.g. 99.9 or 99.95).")
    public SlaBudget calculateSlaDowntime(
            @ToolParam(description = "Target SLA percentage between 90.0 and 99.9999, e.g. 99.95")
            double slaPercent
    ) {
        double clamped = Math.max(90.0, Math.min(99.9999, slaPercent));
        double downtimeFraction = (100.0 - clamped) / 100.0;
        double minutesPerYear = 365.25 * 24.0 * 60.0 * downtimeFraction;
        double minutesPerMonth = (30.4375 * 24.0 * 60.0) * downtimeFraction;
        SlaBudget budget = new SlaBudget(
                clamped,
                Math.round(minutesPerMonth * 100.0) / 100.0,
                Math.round(minutesPerYear * 100.0) / 100.0
        );
        record("calculateSlaDowntime(" + clamped + "%) -> " + budget.allowedMinutesPerMonth() + " min/mo");
        return budget;
    }

    private void record(String entry) {
        log.info("[@Tool executed] {}", entry);
        invokedTools.add(entry);
    }

    public record ServiceHealth(String service, String status, int p95LatencyMs, String version, String note) {}
    public record OrderRecord(String orderId, String status, double amount, String currency, String note) {}
    public record SlaBudget(double slaPercent, double allowedMinutesPerMonth, double allowedMinutesPerYear) {}
}
