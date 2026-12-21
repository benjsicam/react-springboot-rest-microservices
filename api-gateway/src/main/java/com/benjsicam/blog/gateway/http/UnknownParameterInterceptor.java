package com.benjsicam.blog.gateway.http;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

/**
 * Refuses a query parameter that the endpoint does not take, such as {@code limit} for {@code
 * first}, rather than ignoring it: a client that misspells one learns of it at once. An endpoint
 * takes the {@link RequestParam}s of its method and the components of its {@link ParameterObject}
 * records.
 */
public class UnknownParameterInterceptor implements HandlerInterceptor {

    private final Map<HandlerMethod, Set<String>> known = new ConcurrentHashMap<>();

    @Override
    public boolean preHandle(
            HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method) || request.getQueryString() == null) {
            return true;
        }
        Set<String> names =
                known.computeIfAbsent(method, UnknownParameterInterceptor::parametersOf);
        List<String> unknown = new ArrayList<>();
        for (String name :
                UriComponentsBuilder.newInstance()
                        .query(request.getQueryString())
                        .build()
                        .getQueryParams()
                        .keySet()) {
            String decoded = UriUtils.decode(name, StandardCharsets.UTF_8);
            if (!names.contains(decoded)) {
                unknown.add("property " + decoded + " should not exist");
            }
        }
        if (!unknown.isEmpty()) {
            throw ApiError.badRequest(unknown);
        }
        return true;
    }

    private static Set<String> parametersOf(HandlerMethod method) {
        Set<String> names = new HashSet<>();
        for (MethodParameter parameter : method.getMethodParameters()) {
            RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
            if (requestParam != null) {
                String name =
                        requestParam.name().isEmpty()
                                ? parameter.getParameterName()
                                : requestParam.name();
                names.add(name);
            }
            if (parameter.hasParameterAnnotation(ParameterObject.class)
                    && parameter.getParameterType().isRecord()) {
                for (RecordComponent component :
                        parameter.getParameterType().getRecordComponents()) {
                    names.add(component.getName());
                }
            }
        }
        return names;
    }
}
