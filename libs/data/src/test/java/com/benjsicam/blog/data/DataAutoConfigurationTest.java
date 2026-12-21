package com.benjsicam.blog.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.benjsicam.blog.data.cache.EntityCache;
import com.benjsicam.blog.data.errors.DataErrorMapper;
import com.benjsicam.blog.data.jpa.DatabaseReadinessCheck;
import com.benjsicam.blog.data.search.SearchFeed;
import com.benjsicam.blog.data.search.SearchFeedGrpcService;
import com.benjsicam.blog.data.search.SearchSource;
import io.lettuce.core.ClientOptions;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

class DataAutoConfigurationTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(DataAutoConfiguration.class));

    @Test
    void setsUpWhatTheServiceHas() {
        runner.withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .withBean(JdbcClient.class, () -> mock(JdbcClient.class))
                .withBean(
                        SearchSource.class,
                        () ->
                                new SearchSource() {
                                    @Override
                                    public String table() {
                                        return "posts";
                                    }

                                    @Override
                                    public List<com.benjsicam.blog.proto.search.SearchDocument>
                                            load(List<java.util.UUID> ids) {
                                        return List.of();
                                    }
                                })
                .withPropertyValues("blog.data.schema=blog", "blog.data.cache-ttl=10s")
                .run(context -> {
                    assertThat(context).hasSingleBean(DataErrorMapper.class);
                    assertThat(context).hasSingleBean(EntityCache.class);
                    assertThat(context).hasSingleBean(DatabaseReadinessCheck.class);
                    assertThat(context).hasSingleBean(SearchFeed.class);
                    assertThat(context).hasSingleBean(SearchFeedGrpcService.class);
                    assertThat(context.getBean(DataProperties.class).schema()).isEqualTo("blog");

                    ClientOptions.Builder options = ClientOptions.builder();
                    context.getBean(LettuceClientOptionsBuilderCustomizer.class).customize(options);
                    assertThat(options.build().getDisconnectedBehavior())
                            .isEqualTo(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
                });
    }

    @Test
    void leavesOutWhatTheServiceLacks() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(DataErrorMapper.class);
            assertThat(context).doesNotHaveBean(EntityCache.class);
            assertThat(context).doesNotHaveBean(SearchFeed.class);
            assertThat(context.getBean(DataProperties.class).cacheTtl()).hasSeconds(300);
        });
    }
}
