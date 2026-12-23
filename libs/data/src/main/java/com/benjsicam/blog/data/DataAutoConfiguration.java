package com.benjsicam.blog.data;

import com.benjsicam.blog.data.cache.EntityCache;
import com.benjsicam.blog.data.errors.DataErrorMapper;
import com.benjsicam.blog.data.jpa.DatabaseReadinessCheck;
import com.benjsicam.blog.data.search.SearchFeed;
import com.benjsicam.blog.data.search.SearchFeedGrpcService;
import com.benjsicam.blog.data.search.SearchSource;
import io.lettuce.core.ClientOptions;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * What a service that keeps records gets: the gRPC statuses of database errors, the read cache, the
 * database readiness check, and the search feed of its {@link SearchSource}, if it declares one.
 */
@AutoConfiguration(
        afterName = {
            "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration",
            "org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration"
        })
@EnableConfigurationProperties(DataProperties.class)
public class DataAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    DataErrorMapper dataErrorMapper() {
        return new DataErrorMapper();
    }

    /**
     * A cache that cannot be reached fails at once rather than queueing the commands until it is
     * back: reads then go to the database, and writes that must uncache records fail (see {@link
     * EntityCache}).
     */
    @Bean
    LettuceClientOptionsBuilderCustomizer rejectCommandsWhileDisconnected() {
        return builder ->
                builder.disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
    }

    @Bean
    @ConditionalOnBean(StringRedisTemplate.class)
    @ConditionalOnMissingBean
    EntityCache entityCache(
            StringRedisTemplate redis, DataProperties properties, Environment environment) {
        String service = environment.getProperty("spring.application.name", "service");
        return new EntityCache(redis, service, properties.cacheTtl());
    }

    @Bean
    @ConditionalOnBean(JdbcClient.class)
    @ConditionalOnMissingBean
    DatabaseReadinessCheck databaseReadinessCheck(JdbcClient jdbc, DataProperties properties) {
        return new DatabaseReadinessCheck(jdbc, properties.readinessTimeout());
    }

    @Bean
    @ConditionalOnBean({JdbcClient.class, SearchSource.class})
    @ConditionalOnMissingBean
    SearchFeed searchFeed(JdbcClient jdbc, SearchSource source, DataProperties properties) {
        return new SearchFeed(jdbc, source, properties.schema());
    }

    @Bean
    @ConditionalOnBean(SearchFeed.class)
    @ConditionalOnMissingBean
    SearchFeedGrpcService searchFeedGrpcService(SearchFeed feed) {
        return new SearchFeedGrpcService(feed);
    }
}
