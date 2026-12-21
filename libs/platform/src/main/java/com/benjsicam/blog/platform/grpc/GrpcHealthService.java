package com.benjsicam.blog.platform.grpc;

import io.grpc.BindableService;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthCheckResponse;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import io.grpc.health.v1.HealthGrpc;
import io.grpc.stub.StreamObserver;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The standard {@code grpc.health.v1.Health} service, for grpc_health_probe and Kubernetes gRPC
 * probes.
 *
 * <ul>
 *   <li>{@code ""} (the whole server) and the name of each of the service's own gRPC services
 *       report readiness: SERVING only when every {@link ReadinessCheck} passes (the database
 *       answers, for instance).
 *   <li>{@code liveness} reports that the process is up, without touching any dependency, so that
 *       an outage takes pods out of rotation instead of restarting them.
 *   <li>Any other name is SERVICE_UNKNOWN.
 * </ul>
 */
public class GrpcHealthService extends HealthGrpc.HealthImplBase {

    /** The service name that liveness probes check. */
    public static final String LIVENESS = "liveness";

    private static final Logger log = LoggerFactory.getLogger(GrpcHealthService.class);

    private final List<ReadinessCheck> checks;
    private final Supplier<List<BindableService>> services;
    private volatile Set<String> serviceNames;

    /**
     * @param checks what the service needs to serve
     * @param services the gRPC services of the server, read on the first check (they include this
     *     one)
     */
    public GrpcHealthService(
            List<ReadinessCheck> checks, Supplier<List<BindableService>> services) {
        this.checks = List.copyOf(checks);
        this.services = services;
    }

    @Override
    public void check(
            HealthCheckRequest request, StreamObserver<HealthCheckResponse> responseObserver) {
        responseObserver.onNext(response(statusOf(request.getService())));
        responseObserver.onCompleted();
    }

    /**
     * Answers once, with the status a check would give, as grpc_health_probe and kubelet only
     * check.
     */
    @Override
    public void watch(
            HealthCheckRequest request, StreamObserver<HealthCheckResponse> responseObserver) {
        check(request, responseObserver);
    }

    /** The status of the service of this name. */
    public ServingStatus statusOf(String service) {
        if (LIVENESS.equals(service)) {
            return ServingStatus.SERVING;
        }
        if (!serviceNames().contains(service)) {
            return ServingStatus.SERVICE_UNKNOWN;
        }
        return isReady() ? ServingStatus.SERVING : ServingStatus.NOT_SERVING;
    }

    private boolean isReady() {
        for (ReadinessCheck check : checks) {
            try {
                if (!check.isReady()) {
                    return false;
                }
            } catch (RuntimeException error) {
                log.warn("Readiness check failed", error);
                return false;
            }
        }
        return true;
    }

    private Set<String> serviceNames() {
        Set<String> names = serviceNames;
        if (names == null) {
            Set<String> found = new HashSet<>();
            found.add("");
            for (BindableService service : services.get()) {
                found.add(service.bindService().getServiceDescriptor().getName());
            }
            found.remove(HealthGrpc.SERVICE_NAME);
            names = Set.copyOf(found);
            serviceNames = names;
        }
        return names;
    }

    private static HealthCheckResponse response(ServingStatus status) {
        return HealthCheckResponse.newBuilder().setStatus(status).build();
    }
}
