package com.benjsicam.blog.gateway.users;

import com.benjsicam.blog.gateway.http.ErrorMessages;
import com.benjsicam.blog.gateway.http.RecordId;
import com.benjsicam.blog.gateway.openapi.ApiErrors;
import com.benjsicam.blog.gateway.openapi.SignedIn;
import com.benjsicam.blog.gateway.query.CountDto;
import com.benjsicam.blog.gateway.query.JsonParams;
import com.benjsicam.blog.gateway.query.ListQueries;
import com.benjsicam.blog.gateway.query.PageInfoDto;
import com.benjsicam.blog.gateway.users.UserInputs.UserCountQuery;
import com.benjsicam.blog.gateway.users.UserInputs.UserOrderByInput;
import com.benjsicam.blog.gateway.users.UserInputs.UserWhereInput;
import com.benjsicam.blog.gateway.users.UserInputs.UsersQuery;
import com.benjsicam.blog.proto.commons.Id;
import com.benjsicam.blog.proto.user.FindUsersPayload;
import com.benjsicam.blog.proto.user.UserEdge;
import com.benjsicam.blog.proto.user.UsersServiceGrpc.UsersServiceBlockingStub;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Map;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** The users, as anyone signed in sees them: without their emails. */
@RestController
@Tag(name = "users")
public class UsersController {

    private final UsersServiceBlockingStub users;
    private final JsonParams jsonParams;

    public UsersController(UsersServiceBlockingStub users, JsonParams jsonParams) {
        this.users = users;
        this.jsonParams = jsonParams;
    }

    @GetMapping("/users")
    @Operation(summary = "List users", description = "A page of users, searched by name with q.")
    @SignedIn
    @ApiErrors(400)
    public UsersPage getUsers(@Valid @ParameterObject UsersQuery query) {
        String where =
                ListQueries.where(
                        ListQueries.search("name", query.q()),
                        jsonParams.object("where", query.where(), UserWhereInput.class));
        String orderBy =
                ListQueries.orderBy(
                        jsonParams.list("orderBy", query.orderBy(), UserOrderByInput.class),
                        Map.of());
        ListQueries.Page page =
                new ListQueries.Page(query.first(), query.last(), query.before(), query.after());
        FindUsersPayload payload = users.findMany(ListQueries.findMany(where, orderBy, page));
        return new UsersPage(
                payload.getEdgesList().stream()
                        .map(UserEdge::getNode)
                        .map(PublicUserDto::from)
                        .toList(),
                PageInfoDto.from(payload.getPageInfo()));
    }

    @GetMapping("/users/count")
    @Operation(summary = "Count users")
    @SignedIn
    @ApiErrors(400)
    public CountDto getUserCount(@Valid @ParameterObject UserCountQuery query) {
        String where =
                ListQueries.where(
                        ListQueries.search("name", query.q()),
                        jsonParams.object("where", query.where(), UserWhereInput.class));
        return new CountDto(users.count(ListQueries.count(where)).getCount());
    }

    @GetMapping("/users/{id}")
    @Operation(
            summary = "Get a user",
            description = "Their public profile: an email is shown to its owner only, on GET /me.")
    @SignedIn
    @ApiErrors({400, 404})
    public PublicUserDto getUser(
            @PathVariable @RecordId(message = ErrorMessages.UUID_EXPECTED) String id) {
        return PublicUserDto.from(users.findUnique(Id.newBuilder().setId(id).build()));
    }
}
