package com.benjsicam.blog.data.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.benjsicam.blog.data.PostgresContainers;
import com.benjsicam.blog.data.jpa.Note;
import com.benjsicam.blog.proto.search.RecordType;
import com.benjsicam.blog.proto.search.SearchChange;
import com.benjsicam.blog.proto.search.SearchDocument;
import io.grpc.StatusRuntimeException;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.postgresql.PostgreSQLContainer;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(SearchFeedIT.Containers.class)
class SearchFeedIT {

    @TestConfiguration(proxyBeanMethods = false)
    static class Containers {
        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return PostgresContainers.POSTGRES;
        }
    }

    @Autowired private EntityManager entityManager;

    @Autowired private JdbcClient jdbc;

    private SearchFeed feed;

    @BeforeEach
    void setUp() {
        jdbc.sql("DELETE FROM search_outbox").update();
        feed = new SearchFeed(jdbc, new NotesSource(), "public");
    }

    @Test
    void queuesEveryChangeAndListsItWithTheRecordAsItIsNow() {
        Note note = new Note("First", "Body", null, true, null);
        entityManager.persist(note);
        entityManager.flush();
        note.setTitle("First, edited");
        entityManager.flush();

        List<SearchChange> changes = feed.listChanges(0);

        assertThat(changes).hasSize(2);
        assertThat(changes.get(0).getSequence()).isLessThan(changes.get(1).getSequence());
        assertThat(changes)
                .allSatisfy(change -> {
                    assertThat(change.getId()).isEqualTo(note.getId().toString());
                    assertThat(change.getDocument().getTitle()).isEqualTo("First, edited");
                });
    }

    @Test
    void listsADeletedRecordWithoutADocument() {
        Note note = new Note("Gone", null, null, null, null);
        entityManager.persist(note);
        entityManager.flush();
        entityManager.remove(note);
        entityManager.flush();

        List<SearchChange> changes = feed.listChanges(10);

        assertThat(changes)
                .hasSize(2)
                .allSatisfy(change -> assertThat(change.hasDocument()).isFalse());
    }

    @Test
    void takesAcknowledgedChangesOffTheQueue() {
        for (int index = 0; index < 3; index++) {
            entityManager.persist(new Note("Note " + index, null, null, null, null));
        }
        entityManager.flush();
        List<SearchChange> changes = feed.listChanges(2);
        assertThat(changes).hasSize(2);

        feed.ackChanges(List.of(changes.get(1).getSequence()));

        List<SearchChange> left = feed.listChanges(0);
        assertThat(left)
                .extracting(SearchChange::getSequence)
                .doesNotContain(changes.get(1).getSequence());
        assertThat(left).hasSize(2);
        feed.ackChanges(List.of());
    }

    @Test
    void queuesEveryRecordForAReindex() {
        assertThat(feed.queueReindex()).isZero();
        entityManager.persist(new Note("One", null, null, null, null));
        entityManager.persist(new Note("Two", null, null, null, null));
        entityManager.flush();
        jdbc.sql("DELETE FROM search_outbox").update();

        long last = feed.queueReindex();

        List<SearchChange> changes = feed.listChanges(0);
        assertThat(changes).hasSize(2);
        assertThat(changes.getLast().getSequence()).isEqualTo(last);
    }

    @Test
    void refusesPagesAndAcksTooLarge() {
        assertThatThrownBy(() -> feed.listChanges(1001))
                .isInstanceOf(StatusRuntimeException.class)
                .hasMessageContaining("The page size must be between 1 and 1000.");
        assertThatThrownBy(() -> feed.listChanges(-1)).isInstanceOf(StatusRuntimeException.class);
        assertThatThrownBy(() -> feed.ackChanges(Collections.nCopies(1001, 1L)))
                .isInstanceOf(StatusRuntimeException.class)
                .hasMessageContaining("Too many sequences.");
    }

    @Test
    void quotesTheSchemaAndTable() {
        assertThat(SearchFeed.qualified("my\"schema", "notes"))
                .isEqualTo("\"my\"\"schema\".\"notes\"");
    }

    private final class NotesSource implements SearchSource {
        @Override
        public String table() {
            return "notes";
        }

        @Override
        public List<SearchDocument> load(List<UUID> ids) {
            List<SearchDocument> documents = new ArrayList<>();
            for (UUID id : ids) {
                Note note = entityManager.find(Note.class, id);
                if (note != null) {
                    documents.add(
                            SearchDocument.newBuilder()
                                    .setType(RecordType.RECORD_TYPE_POST)
                                    .setId(id.toString())
                                    .setTitle(note.getTitle())
                                    .build());
                }
            }
            return documents;
        }
    }
}
