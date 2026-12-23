package com.benjsicam.blog.gateway.health;

import com.benjsicam.blog.gateway.grpc.GrpcClientsConfiguration;
import com.benjsicam.blog.gateway.grpc.GrpcClientsConfiguration.ServiceChannels;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthCheckResponse;
import io.grpc.health.v1.HealthGrpc;
import io.grpc.health.v1.HealthGrpc.HealthBlockingStub;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP health endpoints for Docker Compose and Kubernetes. GET /healthz is liveness: the gateway
 * process is up and serving HTTP. GET /readyz is readiness: every microservice the API needs
 * answers grpc.health.v1 Check with SERVING. search-svc is left out, as only search needs it, and
 * answers 503 while it is down.
 */
@RestController
@Tag(name = "health")
public class HealthController {

    /** How long each microservice has to answer. */
    static final Duration TIMEOUT = Duration.ofSeconds(3);

    /**
     * The paths that the probes call every few seconds, whose requests are neither logged nor
     * traced.
     */
    public static final Set<String> PROBE_PATHS = Set.of("/healthz", "/readyz");

    private static final Logger log = LoggerFactory.getLogger(HealthController.class);

    /**
     * The status of a microservice: what grpc.health.v1 answers, or UNREACHABLE when it does not.
     */
    public enum ServiceStatus {
        UNKNOWN,
        SERVING,
        NOT_SERVING,
        SERVICE_UNKNOWN,
        UNREACHABLE
    }

    @Schema(name = "Liveness")
    public record Liveness(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "ok")
                    String status) {}

    @Schema(name = "Readiness")
    public record Readiness(
            @Schema(
                            requiredMode = Schema.RequiredMode.REQUIRED,
                            allowableValues = {"ok", "error"})
                    String status,
            @Schema(
                            requiredMode = Schema.RequiredMode.REQUIRED,
                            description = "The status of each microservice")
                    Map<String, ServiceStatus> services) {}

    private final Map<String, HealthBlockingStub> services = new LinkedHashMap<>();
    private final AsyncTaskExecutor executor;

    public HealthController(
            ServiceChannels channels,
            @Qualifier("applicationTaskExecutor") AsyncTaskExecutor executor) {
        for (String name : GrpcClientsConfiguration.REQUIRED) {
            services.put(name, HealthGrpc.newBlockingStub(channels.get(name)));
        }
        this.executor = executor;
    }

    @GetMapping("/healthz")
    @Operation(summary = "Liveness", description = "The gateway is up.")
    public Liveness healthz() {
        return new Liveness("ok");
    }

    @GetMapping("/readyz")
    @Operation(summary = "Readiness", description = "Every microservice reports SERVING.")
    @ApiResponse(responseCode = "200", description = "OK")
    @ApiResponse(
            responseCode = "503",
            description = "A microservice is not serving",
            content = @Content(schema = @Schema(implementation = Readiness.class)))
    public ResponseEntity<Readiness> readyz() {
        Map<String, CompletableFuture<ServiceStatus>> checks = new LinkedHashMap<>();
        services.forEach((name, service) ->
                checks.put(
                        name, CompletableFuture.supplyAsync(() -> check(name, service), executor)));

        Map<String, ServiceStatus> statuses = new LinkedHashMap<>();
        checks.forEach((name, check) -> statuses.put(name, check.join()));
        boolean ready =
                statuses.values().stream().allMatch(status -> status == ServiceStatus.SERVING);

        // Probes do not log their requests, so a gateway that is not ready says why here
        if (!ready) {
            log.atWarn().addKeyValue("services", statuses).log("Not ready");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(new Readiness("error", statuses));
        }
        return ResponseEntity.ok(new Readiness("ok", statuses));
    }

    private static ServiceStatus check(String name, HealthBlockingStub service) {
        try {
            HealthCheckResponse response =
                    service.withDeadlineAfter(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
                            .check(HealthCheckRequest.newBuilder().setService("").build());
            return switch (response.getStatus()) {
                case SERVING -> ServiceStatus.SERVING;
                case NOT_SERVING -> ServiceStatus.NOT_SERVING;
                case SERVICE_UNKNOWN -> ServiceStatus.SERVICE_UNKNOWN;
                default -> ServiceStatus.UNKNOWN;
            };
        } catch (RuntimeException e) {
            log.atWarn().setCause(e).addKeyValue("backend", name).log("Health check failed");
            return ServiceStatus.UNREACHABLE;
        }
    }
}
