package com.benjsicam.blog.search.opensearch;

import com.benjsicam.blog.search.SearchProperties;
import io.micrometer.observation.ObservationRegistry;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.apache.hc.client5.http.auth.AuthScope;
import org.apache.hc.client5.http.auth.UsernamePasswordCredentials;
import org.apache.hc.client5.http.impl.auth.BasicCredentialsProvider;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.util.Timeout;
import org.opensearch.client.json.jackson3.JacksonJsonpMapper;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.transport.OpenSearchTransport;
import org.opensearch.client.transport.httpclient5.ApacheHttpClient5TransportBuilder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/** The client of the OpenSearch cluster, and the search index in it. */
@Configuration(proxyBeanMethods = false)
public class OpenSearchConfiguration {

    /**
     * The cluster, whose client's transport is closed with the application. The transport is not a
     * bean of its own: Spring would introspect its class, whose optional Reactor methods are not on
     * the classpath.
     */
    @Bean
    SearchCluster searchCluster(
            SearchProperties properties, ObjectProvider<ObservationRegistry> observations) {
        return new SearchCluster(
                new OpenSearchClient(transport(properties.opensearch())),
                observations.getIfAvailable(() -> ObservationRegistry.NOOP));
    }

    static OpenSearchTransport transport(SearchProperties.OpenSearch settings) {
        URI url = parse(settings.url());
        HttpHost host = new HttpHost(url.getScheme(), url.getHost(), portOf(url));
        Timeout timeout = Timeout.of(SearchCluster.REQUEST_TIMEOUT);

        String[] userInfo =
                url.getRawUserInfo() == null ? new String[0] : url.getRawUserInfo().split(":", 2);
        String username =
                StringUtils.hasText(settings.username())
                        ? settings.username()
                        : decoded(userInfo, 0);
        String password =
                StringUtils.hasText(settings.password())
                        ? settings.password()
                        : decoded(userInfo, 1);

        ApacheHttpClient5TransportBuilder builder =
                ApacheHttpClient5TransportBuilder.builder(host)
                        .setMapper(new JacksonJsonpMapper())
                        .setAutomaticRetriesDisabled(true)
                        .setConnectionConfigCallback(config -> config.setConnectTimeout(timeout))
                        .setRequestConfigCallback(config -> config.setResponseTimeout(timeout));
        if (StringUtils.hasLength(url.getPath()) && !url.getPath().equals("/")) {
            builder.setPathPrefix(url.getPath());
        }
        if (StringUtils.hasText(username)) {
            BasicCredentialsProvider credentials = new BasicCredentialsProvider();
            credentials.setCredentials(
                    new AuthScope(host),
                    new UsernamePasswordCredentials(username, password.toCharArray()));
            builder.setHttpClientConfigCallback(
                    client -> client.setDefaultCredentialsProvider(credentials));
        }
        return builder.build();
    }

    /** The cluster's address, which is not quoted in the error: it may hold a password. */
    private static URI parse(String url) {
        try {
            URI parsed = URI.create(url);
            if (parsed.getScheme() == null || parsed.getHost() == null) {
                throw new IllegalArgumentException("no scheme or host");
            }
            return parsed;
        } catch (IllegalArgumentException error) {
            throw new IllegalStateException("opensearch: invalid OPENSEARCH_URL");
        }
    }

    private static int portOf(URI url) {
        if (url.getPort() != -1) {
            return url.getPort();
        }
        return "https".equalsIgnoreCase(url.getScheme()) ? 443 : 80;
    }

    /** A part of the url's user info, percent-decoded ("+" is a plus there, not a space). */
    private static String decoded(String[] parts, int index) {
        if (parts.length <= index) {
            return "";
        }
        return URLDecoder.decode(parts[index].replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    @Bean
    SearchIndex searchIndex(SearchCluster cluster, SearchProperties properties) {
        return new SearchIndex(cluster, properties.index());
    }

    @Bean
    OpenSearchReadinessCheck openSearchReadinessCheck(SearchCluster cluster) {
        return new OpenSearchReadinessCheck(cluster);
    }
}
