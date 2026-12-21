package com.benjsicam.blog.data.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.benjsicam.blog.data.PostgresContainers;
import com.benjsicam.blog.data.errors.InvalidDataException;
import com.benjsicam.blog.data.jpa.Note;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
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
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(RecordQueriesIT.Containers.class)
class RecordQueriesIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final UUID ALICE = UUID.fromString("0190a000-0000-7000-8000-000000000001");
    private static final UUID BOB = UUID.fromString("0190a000-0000-7000-8000-000000000002");

    @TestConfiguration(proxyBeanMethods = false)
    static class Containers {
        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return PostgresContainers.POSTGRES;
        }
    }

    @Autowired private EntityManager entityManager;

    private RecordQueries<Note> queries;
    private List<Note> notes;

    @BeforeEach
    void seed() {
        queries = new RecordQueries<>(entityManager, Note.class, Note.FIELDS, Note::getId);
        notes = new ArrayList<>();
        notes.add(new Note("Alpha", "First 100% post", 3, true, ALICE));
        notes.add(new Note("beta", null, null, false, BOB));
        notes.add(new Note("Gamma", "third_post", 1, null, ALICE));
        notes.add(new Note("delta", "Fourth", 3, true, null));
        notes.add(new Note("Epsilon", null, 2, true, BOB));
        notes.add(new Note("zeta", "Sixth", null, false, ALICE));
        notes.add(new Note("Alpha", "Seventh", 5, true, BOB));
        for (Note note : notes) {
            entityManager.persist(note);
        }
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    void pagesByIdByDefault() {
        Connection<Note> page = queries.findPage(arguments(null, null, 3, null, null));

        assertThat(ids(page)).containsExactlyElementsOf(sortedIds().subList(0, 3));
        assertThat(page.pageInfo().hasNextPage()).isTrue();
        assertThat(page.pageInfo().hasPreviousPage()).isFalse();
        assertThat(page.pageInfo().startCursor())
                .isEqualTo(Cursors.encode(sortedIds().getFirst().toString()));
    }

    @Test
    void walksEveryPageForwardAndBackwardInTheSameOrder() {
        for (String orderBy :
                List.of(
                        "{\"rank\":\"asc\"}",
                        "{\"rank\":\"desc\"}",
                        "[{\"title\":\"asc\"},{\"body\":\"desc\"}]",
                        "[{\"published\":\"desc\"},{\"rank\":\"asc\"}]",
                        "{\"id\":\"desc\"}")) {
            List<UUID> all = ids(queries.findPage(arguments(null, orderBy, 100, null, null)));
            assertThat(all).hasSize(notes.size());

            List<UUID> forward = new ArrayList<>();
            String after = null;
            boolean hasNext = true;
            while (hasNext) {
                Connection<Note> page = queries.findPage(arguments(null, orderBy, 2, null, after));
                forward.addAll(ids(page));
                hasNext = page.pageInfo().hasNextPage();
                after = page.pageInfo().endCursor();
            }
            assertThat(forward).as(orderBy).containsExactlyElementsOf(all);

            List<UUID> backward = new ArrayList<>();
            String before = Cursors.encode(all.getLast().toString());
            backward.add(all.getLast());
            boolean hasPrevious = true;
            while (hasPrevious) {
                Connection<Note> page = queries.findPage(arguments(null, orderBy, 2, before, null));
                backward.addAll(0, ids(page));
                hasPrevious = page.pageInfo().hasPreviousPage();
                before = page.pageInfo().startCursor();
                assertThat(page.pageInfo().hasNextPage()).isTrue();
            }
            assertThat(backward).as(orderBy).containsExactlyElementsOf(all);
        }
    }

    @Test
    void sortsNullsLastGoingUpAndFirstGoingDown() {
        List<Integer> up =
                ranks(queries.findPage(arguments(null, "{\"rank\":\"asc\"}", 10, null, null)));
        List<Integer> down =
                ranks(queries.findPage(arguments(null, "{\"rank\":\"desc\"}", 10, null, null)));

        assertThat(up).containsExactly(1, 2, 3, 3, 5, null, null);
        assertThat(down).containsExactly(null, null, 5, 3, 3, 2, 1);
    }

    @Test
    void givesAnEmptyPageAfterARecordThatNoLongerExists() {
        String gone = Cursors.encode(UUID.randomUUID().toString());

        Connection<Note> after = queries.findPage(arguments(null, null, 2, null, gone));
        Connection<Note> before = queries.findPage(arguments(null, null, 2, gone, null));

        assertThat(after.edges()).isEmpty();
        assertThat(after.pageInfo().hasPreviousPage()).isTrue();
        assertThat(after.pageInfo().startCursor()).isEmpty();
        assertThat(before.edges()).isEmpty();
        assertThat(before.pageInfo().hasNextPage()).isTrue();
    }

    @Test
    void refusesCursorsThatAreNotIds() {
        assertThatThrownBy(() -> queries.findPage(arguments(null, null, 2, null, "not a cursor")))
                .isInstanceOf(InvalidQueryException.class)
                .hasMessage("Invalid cursor.");
        assertThatThrownBy(() ->
                        queries.findPage(arguments(null, null, 2, null, Cursors.encode("abc"))))
                .isInstanceOf(InvalidQueryException.class)
                .hasMessage("Invalid cursor.");
    }

    @Test
    void filtersStrings() {
        assertThat(titles("{\"title\":\"Alpha\"}")).containsExactly("Alpha", "Alpha");
        assertThat(titles("{\"title\":{\"equals\":\"alpha\",\"mode\":\"insensitive\"}}"))
                .containsExactly("Alpha", "Alpha");
        assertThat(titles("{\"title\":{\"contains\":\"ET\",\"mode\":\"insensitive\"}}"))
                .containsExactly("beta", "zeta");
        assertThat(titles("{\"title\":{\"contains\":\"ET\"}}")).isEmpty();
        assertThat(titles("{\"title\":{\"startsWith\":\"E\"}}")).containsExactly("Epsilon");
        assertThat(titles("{\"title\":{\"endsWith\":\"ta\"}}"))
                .containsExactly("beta", "delta", "zeta");
        assertThat(titles("{\"title\":{\"in\":[\"beta\",\"zeta\"]}}"))
                .containsExactly("beta", "zeta");
        assertThat(titles("{\"title\":{\"in\":[]}}")).isEmpty();
        assertThat(titles("{\"title\":{\"notIn\":[]}}")).hasSize(7);
        assertThat(titles("{\"title\":{\"notIn\":[\"Alpha\"]}}")).hasSize(5);
        assertThat(titles("{\"title\":{\"gte\":\"beta\",\"lte\":\"delta\"}}"))
                .containsExactly("beta", "delta");
        assertThat(titles("{\"title\":{\"not\":{\"startsWith\":\"A\"}}}")).hasSize(5);
        assertThat(titles("{\"title\":{\"not\":\"Alpha\"}}")).hasSize(5);
    }

    @Test
    void treatsLikeWildcardsAsText() {
        assertThat(titles("{\"body\":{\"contains\":\"100%\"}}")).containsExactly("Alpha");
        assertThat(titles("{\"body\":{\"contains\":\"d_p\"}}")).containsExactly("Gamma");
        assertThat(titles("{\"body\":{\"contains\":\"_\"}}")).containsExactly("Gamma");
    }

    @Test
    void filtersNulls() {
        assertThat(titles("{\"body\":null}")).containsExactly("beta", "Epsilon");
        assertThat(titles("{\"body\":{\"equals\":null}}")).containsExactly("beta", "Epsilon");
        assertThat(titles("{\"body\":{\"not\":null}}")).hasSize(5);
        // As in SQL, a comparison never matches a null field
        assertThat(titles("{\"body\":{\"not\":\"Fourth\"}}")).hasSize(4);
    }

    @Test
    void filtersNumbersBooleansIdsAndDates() {
        assertThat(titles("{\"rank\":3}")).containsExactly("Alpha", "delta");
        assertThat(titles("{\"rank\":{\"gt\":2,\"lte\":5}}"))
                .containsExactly("Alpha", "delta", "Alpha");
        assertThat(titles("{\"rank\":{\"in\":[1,2]}}")).containsExactly("Gamma", "Epsilon");
        assertThat(titles("{\"published\":true}")).hasSize(4);
        assertThat(titles("{\"published\":{\"not\":true}}")).containsExactly("beta", "zeta");
        assertThat(titles("{\"author\":\"" + BOB + "\"}"))
                .containsExactly("beta", "Epsilon", "Alpha");
        assertThat(
                        titles(
                                "{\"author\":{\"in\":[\""
                                        + BOB
                                        + "\"],\"not\":{\"equals\":\""
                                        + ALICE
                                        + "\"}}}"))
                .hasSize(3);
        assertThat(titles("{\"createdAt\":{\"lt\":\"2000-01-01T00:00:00.000Z\"}}")).isEmpty();
        assertThat(titles("{\"createdAt\":{\"gte\":\"2000-01-01T00:00:00+08:00\"}}")).hasSize(7);
    }

    @Test
    void combinesFilters() {
        assertThat(titles("{\"AND\":[{\"published\":true},{\"author\":\"" + BOB + "\"}]}"))
                .containsExactly("Epsilon", "Alpha");
        assertThat(titles("{\"OR\":[{\"title\":\"beta\"},{\"rank\":1}]}"))
                .containsExactly("beta", "Gamma");
        assertThat(titles("{\"OR\":{\"title\":\"beta\"}}")).containsExactly("beta");
        assertThat(titles("{\"OR\":[]}")).isEmpty();
        assertThat(titles("{\"AND\":[]}")).hasSize(7);
        assertThat(titles("{\"NOT\":[{\"published\":true},{\"published\":false}]}")).isEmpty();
        assertThat(titles("{\"NOT\":{\"title\":\"Alpha\"},\"rank\":{\"not\":null}}"))
                .containsExactly("Gamma", "delta", "Epsilon");
    }

    @Test
    void refusesUnknownFieldsOperatorsAndValues() {
        for (String where :
                List.of(
                        "{\"password\":\"x\"}",
                        "{\"title\":{\"like\":\"x\"}}",
                        "{\"title\":1}",
                        "{\"rank\":\"1\"}",
                        "{\"rank\":1.5}",
                        "{\"rank\":{\"contains\":\"1\"}}",
                        "{\"rank\":{\"mode\":\"insensitive\"}}",
                        "{\"title\":{\"mode\":\"loud\"}}",
                        "{\"published\":{\"gt\":false}}",
                        "{\"published\":\"yes\"}",
                        "{\"createdAt\":{\"lt\":\"yesterday\"}}",
                        "{\"title\":{\"in\":\"Alpha\"}}",
                        "{\"AND\":[1]}")) {
            assertThatThrownBy(() -> queries.count(json(where)))
                    .as(where)
                    .isInstanceOf(InvalidQueryException.class)
                    .hasMessage("Invalid query.");
        }
        assertThatThrownBy(() ->
                        queries.findPage(arguments(null, "{\"secret\":\"asc\"}", 1, null, null)))
                .isInstanceOf(InvalidQueryException.class);
        assertThatThrownBy(() -> queries.select(Set.of("title", "secret")))
                .isInstanceOf(InvalidQueryException.class);
    }

    @Test
    void refusesFiltersNestedTooDeep() {
        String where =
                "{\"NOT\":".repeat(WhereTranslator.MAX_DEPTH + 2)
                        + "{}"
                        + "}".repeat(WhereTranslator.MAX_DEPTH + 2);

        assertThatThrownBy(() -> queries.count(json(where)))
                .isInstanceOf(InvalidQueryException.class);
    }

    @Test
    void refusesIdsThatAreNotUuidsAsInvalidData() {
        assertThatThrownBy(() -> queries.count(json("{\"author\":\"nope\"}")))
                .isInstanceOf(InvalidDataException.class);
    }

    @Test
    void countsFindsFirstAndDeletes() {
        JsonNode bobs = json("{\"author\":\"" + BOB + "\"}");

        assertThat(queries.count(bobs)).isEqualTo(3);
        assertThat(queries.count(null)).isEqualTo(7);
        assertThat(queries.findFirst(bobs)).map(Note::getAuthor).contains(BOB);
        assertThat(queries.findFirst(json("{\"title\":\"none\"}"))).isEmpty();

        List<UUID> ids = queries.findIds(bobs, 2);
        assertThat(ids).hasSize(2);
        assertThat(queries.deleteMatching(json("{\"published\":true}"), ids)).isBetween(1, 2);
        assertThat(queries.select(Set.of())).contains("title", "id");
        assertThat(queries.select(Set.of("title"))).containsExactly("title");
    }

    private List<String> titles(String where) {
        return queries.findPage(arguments(where, null, 100, null, null)).edges().stream()
                .map(edge -> edge.node().getTitle())
                .toList();
    }

    private List<UUID> sortedIds() {
        return notes.stream()
                .map(Note::getId)
                .sorted(Comparator.comparing(UUID::toString))
                .toList();
    }

    private static List<UUID> ids(Connection<Note> page) {
        return page.edges().stream().map(edge -> edge.node().getId()).toList();
    }

    private static List<Integer> ranks(Connection<Note> page) {
        return page.edges().stream().map(edge -> edge.node().getRank()).toList();
    }

    private static QueryArguments arguments(
            String where, String orderBy, int take, String before, String after) {
        return new QueryArguments(
                Set.of(),
                QueryArguments.parseWhere(where),
                QueryArguments.parseOrderBy(orderBy),
                take,
                before,
                after);
    }

    private static JsonNode json(String value) {
        return JSON.readTree(value);
    }
}
