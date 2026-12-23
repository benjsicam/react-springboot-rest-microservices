package com.benjsicam.blog.users;

import com.benjsicam.blog.data.cache.EntityCache;
import com.benjsicam.blog.data.jpa.Timestamps;
import com.benjsicam.blog.data.search.SearchSource;
import com.benjsicam.blog.data.store.RecordStore;
import com.benjsicam.blog.proto.search.RecordType;
import com.benjsicam.blog.proto.search.SearchDocument;
import com.benjsicam.blog.proto.user.User;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
class UsersConfiguration {

    @Bean
    RecordStore<UserEntity, User> userStore(
            EntityManager entityManager,
            EntityCache cache,
            PlatformTransactionManager transactionManager) {
        return new RecordStore<>(
                UserEntity.class,
                "user",
                UserEntity.FIELDS,
                UserEntity::getId,
                entityManager,
                cache,
                transactionManager,
                User.getDefaultInstance(),
                UserMapper::toMessage,
                User::getId);
    }

    /** The users as the search index keeps them: by name, never by email, which is theirs alone. */
    @Bean
    SearchSource usersSearchSource(UserRepository users) {
        return new SearchSource() {
            @Override
            public String table() {
                return "users";
            }

            @Override
            public List<SearchDocument> load(List<UUID> ids) {
                return users.findAllById(ids).stream()
                        .map(user -> {
                            SearchDocument.Builder document =
                                    SearchDocument.newBuilder()
                                            .setType(RecordType.RECORD_TYPE_USER)
                                            .setId(user.getId().toString())
                                            .setCreatedAt(Timestamps.format(user.getCreatedAt()))
                                            .setDraft(false);
                            if (user.getName() != null) {
                                document.setName(user.getName());
                            }
                            return document.build();
                        })
                        .toList();
            }
        };
    }
}
