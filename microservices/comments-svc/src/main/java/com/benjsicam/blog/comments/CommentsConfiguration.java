package com.benjsicam.blog.comments;

import com.benjsicam.blog.data.cache.EntityCache;
import com.benjsicam.blog.data.search.SearchSource;
import com.benjsicam.blog.data.store.RecordStore;
import com.benjsicam.blog.proto.comment.Comment;
import com.benjsicam.blog.proto.search.SearchDocument;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
class CommentsConfiguration {

    @Bean
    RecordStore<CommentEntity, Comment> commentStore(
            EntityManager entityManager, EntityCache cache, PlatformTransactionManager transactionManager) {
        return new RecordStore<>(
                CommentEntity.class,
                "comment",
                CommentEntity.FIELDS,
                CommentEntity::getId,
                entityManager,
                cache,
                transactionManager,
                Comment.getDefaultInstance(),
                CommentMapper::toMessage,
                Comment::getId);
    }

    @Bean
    SearchSource commentsSearchSource(CommentRepository comments) {
        return new SearchSource() {
            @Override
            public String table() {
                return "comments";
            }

            @Override
            public List<SearchDocument> load(List<UUID> ids) {
                return comments.findAllById(ids).stream()
                        .map(CommentMapper::toDocument)
                        .toList();
            }
        };
    }
}
