package com.benjsicam.blog.search.opensearch;

import com.benjsicam.blog.platform.grpc.ReadinessCheck;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ready when OpenSearch answers, since searches fail without it. Liveness does not ask it (see the
 * platform's health service), so an OpenSearch outage takes pods out of rotation instead of
 * restarting them.
 */
public class OpenSearchReadinessCheck implements ReadinessCheck {

    private static final Logger log = LoggerFactory.getLogger(OpenSearchReadinessCheck.class);

    private final SearchCluster cluster;

    public OpenSearchReadinessCheck(SearchCluster cluster) {
        this.cluster = cluster;
    }

    @Override
    public boolean isReady() {
        try {
            cluster.ping();
            return true;
        } catch (RuntimeException error) {
            log.atWarn().setCause(error).log("OpenSearch is unavailable");
            return false;
        }
    }
}
