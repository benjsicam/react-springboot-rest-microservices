package com.benjsicam.blog.search.indexing;

import com.benjsicam.blog.proto.search.RecordType;
import com.benjsicam.blog.proto.search.SearchFeedServiceGrpc;
import com.benjsicam.blog.search.SearchProperties;
import com.benjsicam.blog.search.opensearch.SearchIndex;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.GrpcChannelFactory;

/**
 * The feeds of the services whose records are indexed (the gRPC channels users, posts and comments,
 * whose targets are USERS_SVC_URL, POSTS_SVC_URL and COMMENTS_SVC_URL), and the indexer that
 * follows them.
 */
@Configuration(proxyBeanMethods = false)
public class IndexerConfiguration {

    @Bean
    Feed usersFeed(GrpcChannelFactory channels) {
        return feed(RecordType.RECORD_TYPE_USER, channels, "users");
    }

    @Bean
    Feed postsFeed(GrpcChannelFactory channels) {
        return feed(RecordType.RECORD_TYPE_POST, channels, "posts");
    }

    @Bean
    Feed commentsFeed(GrpcChannelFactory channels) {
        return feed(RecordType.RECORD_TYPE_COMMENT, channels, "comments");
    }

    private static Feed feed(RecordType type, GrpcChannelFactory channels, String channel) {
        return new Feed(
                type,
                new GrpcFeedClient(
                        SearchFeedServiceGrpc.newBlockingStub(channels.createChannel(channel))));
    }

    @Bean
    Indexer indexer(
            SearchIndex index,
            List<Feed> feeds,
            SearchProperties properties,
            ObjectProvider<ObservationRegistry> observations) {
        return new Indexer(
                index,
                feeds,
                properties.pollInterval(),
                observations.getIfAvailable(() -> ObservationRegistry.NOOP));
    }
}
