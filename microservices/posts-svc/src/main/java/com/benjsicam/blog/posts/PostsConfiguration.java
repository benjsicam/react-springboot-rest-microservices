package com.benjsicam.blog.posts;

import com.benjsicam.blog.data.cache.EntityCache;
import com.benjsicam.blog.data.search.SearchSource;
import com.benjsicam.blog.data.store.RecordStore;
import com.benjsicam.blog.proto.post.Post;
import com.benjsicam.blog.proto.search.SearchDocument;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
class PostsConfiguration {

    @Bean
    RecordStore<PostEntity, Post> postStore(
            EntityManager entityManager,
            EntityCache cache,
            PlatformTransactionManager transactionManager) {
        return new RecordStore<>(
                PostEntity.class,
                "post",
                PostEntity.FIELDS,
                PostEntity::getId,
                entityManager,
                cache,
                transactionManager,
                Post.getDefaultInstance(),
                PostMapper::toMessage,
                Post::getId);
    }

    @Bean
    SearchSource postsSearchSource(PostRepository posts) {
        return new SearchSource() {
            @Override
            public String table() {
                return "posts";
            }

            @Override
            public List<SearchDocument> load(List<UUID> ids) {
                return posts.findAllById(ids).stream().map(PostMapper::toDocument).toList();
            }
        };
    }
}
