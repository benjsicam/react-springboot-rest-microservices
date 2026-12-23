package com.benjsicam.blog.gateway.openapi;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Serves the OpenAPI document as YAML at /docs/openapi.yaml, beside /docs/openapi.json, as the
 * reference does: springdoc serves it at /docs/openapi.json.yaml. Off in production, with the rest
 * of the API docs.
 */
@Controller
@Hidden
@ConditionalOnProperty(
        name = "springdoc.api-docs.enabled",
        havingValue = "true",
        matchIfMissing = true)
class OpenApiYamlController {

    @GetMapping("/docs/openapi.yaml")
    String yaml() {
        return "forward:/docs/openapi.json.yaml";
    }
}
