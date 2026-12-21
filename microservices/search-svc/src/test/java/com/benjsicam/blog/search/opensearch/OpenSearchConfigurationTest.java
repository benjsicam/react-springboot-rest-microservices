package com.benjsicam.blog.search.opensearch;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.search.SearchProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class OpenSearchConfigurationTest {

    private final ApplicationContextRunner context =
            new ApplicationContextRunner()
                    .withUserConfiguration(OpenSearchConfiguration.class, Properties.class);

    @EnableConfigurationProperties(SearchProperties.class)
    static class Properties {}

    @Test
    void connectsToTheClusterOfTheUrl() {
        context.withPropertyValues(
                        "blog.search.index=test-search",
                        "blog.search.opensearch.url=https://search.example.com/prefix",
                        "blog.search.opensearch.username=admin",
                        "blog.search.opensearch.password=secret")
                .run(started -> {
                    assertThat(started).hasNotFailed();
                    SearchIndex index = started.getBean(SearchIndex.class);
                    assertThat(index.alias()).isEqualTo("test-search");
                    assertThat(index.writeAlias()).isEqualTo("test-search-write");
                    assertThat(index.name()).isEqualTo("test-search-v1");
                    assertThat(started).hasSingleBean(OpenSearchReadinessCheck.class);
                });
    }

    @Test
    void refusesAUrlThatIsNotOneWithoutQuotingIt() {
        context.withPropertyValues("blog.search.opensearch.url=opensearch:secret@9200")
                .run(started -> {
                    assertThat(started).hasFailed();
                    assertThat(started.getStartupFailure())
                            .rootCause()
                            .hasMessage("opensearch: invalid OPENSEARCH_URL")
                            .hasMessageNotContaining("secret");
                });
    }
}
