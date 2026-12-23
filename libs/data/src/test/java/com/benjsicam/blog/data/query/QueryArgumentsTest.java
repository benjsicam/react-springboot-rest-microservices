package com.benjsicam.blog.data.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.benjsicam.blog.proto.commons.Query;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class QueryArgumentsTest {

    @Test
    void readsTheQueryMessageLeavingOutEmptyArguments() {
        QueryArguments arguments =
                QueryArguments.from(
                        Query.newBuilder()
                                .addSelect("title")
                                .setWhere("{\"title\":\"x\"}")
                                .setOrderBy("[{\"createdAt\":\"desc\"},{\"title\":\"asc\"}]")
                                .setTake(5)
                                .setAfter("cursor")
                                .build());

        assertThat(arguments.select()).containsExactly("title");
        assertThat(arguments.where().get("title").stringValue()).isEqualTo("x");
        assertThat(arguments.orderBy())
                .containsExactly(SortField.desc("createdAt"), SortField.asc("title"));
        assertThat(arguments.take()).isEqualTo(5);
        assertThat(arguments.after()).isEqualTo("cursor");
        assertThat(arguments.before()).isNull();

        QueryArguments empty = QueryArguments.from(Query.getDefaultInstance());
        assertThat(empty.where()).isNull();
        assertThat(empty.orderBy()).isEmpty();
        assertThat(empty.after()).isNull();
    }

    @Test
    void readsOneOrderByObject() {
        assertThat(QueryArguments.parseOrderBy("{\"title\":\"asc\"}"))
                .containsExactly(SortField.asc("title"));
    }

    @Test
    void refusesArgumentsOfTheWrongShape() {
        assertThatThrownBy(() -> QueryArguments.parseWhere("{"))
                .isInstanceOf(InvalidQueryException.class)
                .hasMessage("The where argument is not valid JSON.");
        assertThatThrownBy(() -> QueryArguments.parseWhere("[]"))
                .hasMessage("The where argument must be an object.");
        assertThatThrownBy(() -> QueryArguments.parseOrderBy("nope"))
                .hasMessage("The orderBy argument is not valid JSON.");
        assertThatThrownBy(() -> QueryArguments.parseOrderBy("[1]"))
                .hasMessage("The orderBy argument must be an object or a list of objects.");
        assertThatThrownBy(() -> QueryArguments.parseOrderBy("{\"title\":\"up\"}"))
                .hasMessage("Invalid query.");
        assertThatThrownBy(() -> QueryArguments.parseOrderBy("{\"title\":{\"sort\":\"asc\"}}"))
                .hasMessage("Invalid query.");
    }

    @Test
    void tellsEmptyFiltersApart() {
        assertThat(QueryArguments.isEmpty(null)).isTrue();
        assertThat(QueryArguments.isEmpty(QueryArguments.parseWhere("{}"))).isTrue();
        assertThat(QueryArguments.isEmpty(QueryArguments.parseWhere("{\"id\":\"x\"}"))).isFalse();
        assertThat(QueryArguments.where(null).take()).isZero();
    }

    @Test
    void reversesSortFields() {
        assertThat(SortField.asc("title").reversed()).isEqualTo(SortField.desc("title"));
    }

    @Test
    void tellsIdLookupsApart() {
        assertThat(IdLookup.idsOf(arguments("{\"id\":{\"in\":[\"a\",\"b\",\"a\"]}}", 0)))
                .contains(List.of("a", "b"));
        assertThat(IdLookup.idsOf(arguments("{\"id\":{\"in\":[\"a\",\"b\"]}}", 1))).isEmpty();
        assertThat(IdLookup.idsOf(arguments("{\"id\":{\"in\":[\"a\"]},\"title\":\"x\"}", 0)))
                .isEmpty();
        assertThat(IdLookup.idsOf(arguments("{\"id\":{\"in\":[\"a\"],\"not\":\"b\"}}", 0)))
                .isEmpty();
        assertThat(IdLookup.idsOf(arguments("{\"id\":{\"in\":[1]}}", 0))).isEmpty();
        assertThat(IdLookup.idsOf(arguments("{\"id\":{\"in\":\"a\"}}", 0))).isEmpty();
        assertThat(IdLookup.idsOf(arguments("{\"id\":\"a\"}", 0))).isEmpty();
        assertThat(IdLookup.idsOf(arguments(null, 0))).isEmpty();
        assertThat(
                        IdLookup.idsOf(
                                new QueryArguments(
                                        Set.of("id"),
                                        QueryArguments.parseWhere("{\"id\":{\"in\":[\"a\"]}}"),
                                        List.of(),
                                        0,
                                        null,
                                        null)))
                .isEqualTo(Optional.empty());
        assertThat(
                        IdLookup.idsOf(
                                new QueryArguments(
                                        Set.of(),
                                        QueryArguments.parseWhere("{\"id\":{\"in\":[\"a\"]}}"),
                                        List.of(SortField.asc("id")),
                                        0,
                                        null,
                                        null)))
                .isEmpty();
        assertThat(
                        IdLookup.idsOf(
                                new QueryArguments(
                                        Set.of(),
                                        QueryArguments.parseWhere("{\"id\":{\"in\":[\"a\"]}}"),
                                        List.of(),
                                        0,
                                        "c",
                                        null)))
                .isEmpty();
        assertThat(
                        IdLookup.idsOf(
                                new QueryArguments(
                                        Set.of(),
                                        QueryArguments.parseWhere("{\"id\":{\"in\":[\"a\"]}}"),
                                        List.of(),
                                        0,
                                        null,
                                        "c")))
                .isEmpty();
    }

    @Test
    void encodesAndDecodesCursors() {
        String cursor = Cursors.encode("0190a000-0000-7000-8000-000000000001");

        assertThat(cursor).doesNotContain("=").doesNotContain("+").doesNotContain("/");
        assertThat(Cursors.decode(cursor)).isEqualTo("0190a000-0000-7000-8000-000000000001");
        for (String invalid :
                List.of("", "!!!", Cursors.encode(""), "eyJpZCI6MX0", "eyJub3QiOiJpZCJ9")) {
            assertThatThrownBy(() -> Cursors.decode(invalid))
                    .as(invalid)
                    .hasMessage("Invalid cursor.");
        }
    }

    @Test
    void escapesLikeWildcards() {
        assertThat(WhereTranslator.escapeLike("100%_\\")).isEqualTo("100\\%\\_\\\\");
    }

    @Test
    void buildsPagesWithTheirCursors() {
        Connection<String> page = Connection.of(List.of("a", "b"), value -> value, true, false);
        Connection<String> empty = Connection.of(List.<String>of(), value -> value, false, false);

        assertThat(page.pageInfo().startCursor()).isEqualTo(Cursors.encode("a"));
        assertThat(page.pageInfo().endCursor()).isEqualTo(Cursors.encode("b"));
        assertThat(page.map(String::toUpperCase).edges())
                .extracting(Edge::node)
                .containsExactly("A", "B");
        assertThat(empty.pageInfo().startCursor()).isEmpty();
        assertThat(empty.pageInfo().endCursor()).isEmpty();
    }

    private static QueryArguments arguments(String where, int take) {
        return new QueryArguments(
                Set.of(), QueryArguments.parseWhere(where), List.of(), take, null, null);
    }
}
