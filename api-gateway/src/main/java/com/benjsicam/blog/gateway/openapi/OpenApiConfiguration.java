package com.benjsicam.blog.gateway.openapi;

import com.benjsicam.blog.gateway.auth.AuthCookies;
import com.benjsicam.blog.gateway.http.CsrfCheckFilter;
import com.benjsicam.blog.gateway.http.ErrorBody;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ComposedSchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import io.swagger.v3.oas.models.tags.Tag;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.List;
import java.util.Map;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.util.ClassUtils;

/**
 * The OpenAPI document of the API, built from the code by springdoc: the routes of the controllers
 * and the records of their parameters, bodies and responses. Served with Swagger UI on /docs, and
 * as JSON on /docs/openapi.json, outside production. The web app's types are generated from it (see
 * api-gateway/openapi.json).
 */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfiguration {

    static final String ERROR_SCHEMA = "Error";

    static final String DESCRIPTION =
            """
            The API of the blog: accounts, posts and comments, with live posts and comments over Server-Sent Events.

            - **Auth**: log in with `POST /auth/login`, which sets HTTP-only `%1$s` and `%2$s` cookies. On `401`, \
            call `POST /auth/refresh` once, then retry.
            - **CSRF**: a request that changes data (`POST`, `PUT`, `PATCH`, `DELETE`) must be JSON \
            (`content-type: application/json`) or carry an `%3$s` header.
            - **Lists** are paged with cursors (`first`/`after`, `last`/`before`, from `pageInfo`), and take `q` (a \
            search), and `where` (a filter per field, with `AND`, `OR` and `NOT`) and `orderBy` as JSON.
            - **Errors** answer with an `Error` body: a `code` for programs, a `message` for people, and for \
            unexpected errors the `requestId` to quote (also in every response's `x-request-id` header).\
            """
                    .formatted(
                            AuthCookies.ACCESS_TOKEN,
                            AuthCookies.REFRESH_TOKEN,
                            CsrfCheckFilter.HEADER);

    /** The description of each error status an endpoint can answer. */
    static final Map<Integer, String> ERROR_DESCRIPTIONS =
            Map.of(
                    400, "Invalid input (BAD_USER_INPUT, BAD_REQUEST)",
                    401, "Not signed in, or the session has ended (UNAUTHENTICATED)",
                    403,
                            "Another user's record, or a request that failed CSRF prevention (FORBIDDEN)",
                    404, "The record does not exist, or is not yours (NOT_FOUND)",
                    409, "A conflicting change (CONFLICT)",
                    429,
                            "Too many attempts: retry after the Retry-After header (TOO_MANY_REQUESTS)",
                    503,
                            "A service the endpoint needs is down for a moment: retry later (SERVICE_UNAVAILABLE)",
                    500, "An unexpected error, logged with the requestId (INTERNAL_SERVER_ERROR)");

    static final String OPTIONAL_TOKEN_401 =
            "An access token cookie that is invalid or has expired: refresh the"
                    + " session, or send none to read as a visitor (UNAUTHENTICATED)";

    @Bean
    OpenAPI openApi() {
        String cookieDescription = "Set by POST /auth/login and POST /auth/refresh";
        return new OpenAPI()
                .info(new Info().title("REST Blog API").description(DESCRIPTION).version("1.0.0"))
                // Relative, so that Swagger UI calls the gateway it was served by, behind any proxy
                .servers(List.of(new Server().url("/")))
                .components(
                        new Components()
                                .addSecuritySchemes(
                                        AuthCookies.ACCESS_TOKEN,
                                        cookieScheme(AuthCookies.ACCESS_TOKEN, cookieDescription))
                                .addSecuritySchemes(
                                        AuthCookies.REFRESH_TOKEN,
                                        cookieScheme(AuthCookies.REFRESH_TOKEN, cookieDescription)))
                .tags(
                        List.of(
                                new Tag().name("auth").description("Accounts and sessions"),
                                new Tag().name("me").description("The signed-in user's account"),
                                new Tag().name("users"),
                                new Tag().name("posts"),
                                new Tag().name("comments"),
                                new Tag().name("search"),
                                new Tag().name("health").description("Probes")));
    }

    /**
     * Documents what the annotations of {@code openapi} say of each endpoint: who may call it, its
     * errors, events.
     */
    @Bean
    OperationCustomizer apiOperations() {
        return (operation, handler) -> {
            // The method's name, as the web app's generated types call each operation
            operation.setOperationId(handler.getMethod().getName());
            SignedIn signedIn = handler.getMethodAnnotation(SignedIn.class);
            if (signedIn != null) {
                documentSignedIn(operation, signedIn);
            }
            ApiErrors errors = handler.getMethodAnnotation(ApiErrors.class);
            if (errors != null) {
                for (int status : errors.value()) {
                    addError(operation, status, ERROR_DESCRIPTIONS.get(status));
                }
            }
            EventStream stream = handler.getMethodAnnotation(EventStream.class);
            if (stream != null) {
                documentEventStream(operation, stream);
            }
            return operation;
        };
    }

    /**
     * Every operation can also answer 500, with an Error (added once the Error schema is in the
     * document), and the properties that embed another schema say what they hold.
     */
    @Bean
    OpenApiCustomizer serverErrors() {
        return openApi -> {
            ModelConverters.getInstance()
                    .readAll(ErrorBody.class)
                    .forEach(openApi.getComponents()::addSchemas);
            openApi.getPaths()
                    .values()
                    .forEach(path ->
                            path.readOperations()
                                    .forEach(operation ->
                                            addError(operation, 500, ERROR_DESCRIPTIONS.get(500))));
            refineProperties(openApi.getComponents().getSchemas());
        };
    }

    /**
     * Corrects what springdoc makes of some properties of the records that are schemas:
     *
     * <ul>
     *   <li>OpenAPI 3.0 ignores whatever sits beside a {@code $ref}, so that a property that embeds
     *       another schema, such as a post's author, could not say what it holds. Its description
     *       goes in {@code @JsonPropertyDescription} (as a {@code @Schema} description would become
     *       the embedded schema's own), and here into an {@code allOf} of the one schema.
     *   <li>A {@code minLength} of the property's {@code @Schema} wins over the one its Bean
     *       Validation constraints imply: a password's 8 (checked in code, as it counts characters)
     *       over the 0 of {@code @Size(max = 72)}. A {@code minLength} of 0, which says nothing, is
     *       left out.
     *   <li>One of several types (the message of an Error) has no type of its own.
     *   <li>A map (the services of Readiness) keeps its description, which springdoc gives its
     *       values.
     * </ul>
     */
    private static void refineProperties(Map<String, Schema> schemas) {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(
                new AnnotationTypeFilter(io.swagger.v3.oas.annotations.media.Schema.class));
        String basePackage =
                ClassUtils.getPackageName(OpenApiConfiguration.class).replace(".openapi", "");
        for (BeanDefinition candidate : scanner.findCandidateComponents(basePackage)) {
            Class<?> type = ClassUtils.resolveClassName(candidate.getBeanClassName(), null);
            Schema<?> schema =
                    schemas.get(
                            type.getAnnotation(io.swagger.v3.oas.annotations.media.Schema.class)
                                    .name());
            if (!type.isRecord() || schema == null || schema.getProperties() == null) {
                continue;
            }
            for (RecordComponent component : type.getRecordComponents()) {
                Schema<?> property = schema.getProperties().get(component.getName());
                if (property != null) {
                    schema.getProperties()
                            .put(component.getName(), refine(property, component.getAccessor()));
                }
            }
        }
    }

    private static Schema<?> refine(Schema<?> property, Method accessor) {
        JsonPropertyDescription description = accessor.getAnnotation(JsonPropertyDescription.class);
        if (description != null && property.get$ref() != null) {
            Schema<?> reference = new Schema<>().$ref(property.get$ref());
            return new ComposedSchema().addAllOfItem(reference).description(description.value());
        }
        io.swagger.v3.oas.annotations.media.Schema annotation =
                accessor.getAnnotation(io.swagger.v3.oas.annotations.media.Schema.class);
        if (annotation != null && annotation.minLength() > 0) {
            property.setMinLength(annotation.minLength());
        } else if (property.getMinLength() != null && property.getMinLength() == 0) {
            property.setMinLength(null);
        }
        if (property.getOneOf() != null && "object".equals(property.getType())) {
            property.setType(null);
        }
        // The description of a map, which springdoc gives its values
        if (property.getDescription() == null
                && property.getAdditionalProperties() instanceof Schema<?> values) {
            property.setDescription(values.getDescription());
            values.setDescription(null);
        }
        return property;
    }

    private static void documentSignedIn(Operation operation, SignedIn signedIn) {
        SecurityRequirement accessToken =
                new SecurityRequirement().addList(AuthCookies.ACCESS_TOKEN);
        if (signedIn.optional()) {
            // Anyone, or a signed-in user, who sees more
            operation.setSecurity(List.of(new SecurityRequirement(), accessToken));
            addError(operation, 401, OPTIONAL_TOKEN_401);
        } else {
            operation.setSecurity(List.of(accessToken));
            addError(operation, 401, ERROR_DESCRIPTIONS.get(401));
        }
    }

    private static void documentEventStream(Operation operation, EventStream stream) {
        Schema<String> events =
                new StringSchema()
                        .description(
                                "event: %s\ndata: <%s as JSON>"
                                        .formatted(stream.event(), stream.type()));
        ApiResponse ok =
                new ApiResponse()
                        .description(
                                "A stream of `%s` events, whose data is a %s as JSON"
                                        .formatted(stream.event(), stream.type()))
                        .content(
                                new Content()
                                        .addMediaType(
                                                "text/event-stream",
                                                new MediaType().schema(events)));
        responses(operation).addApiResponse("200", ok);
    }

    private static void addError(Operation operation, int status, String description) {
        Schema<?> error = new Schema<>().$ref("#/components/schemas/" + ERROR_SCHEMA);
        ApiResponse response =
                new ApiResponse()
                        .description(description)
                        .content(
                                new Content()
                                        .addMediaType(
                                                org.springframework.http.MediaType
                                                        .APPLICATION_JSON_VALUE,
                                                new MediaType().schema(error)));
        responses(operation).addApiResponse(String.valueOf(status), response);
    }

    private static ApiResponses responses(Operation operation) {
        if (operation.getResponses() == null) {
            operation.setResponses(new ApiResponses());
        }
        return operation.getResponses();
    }

    private static SecurityScheme cookieScheme(String name, String description) {
        return new SecurityScheme()
                .type(SecurityScheme.Type.APIKEY)
                .in(SecurityScheme.In.COOKIE)
                .name(name)
                .description(description);
    }
}
