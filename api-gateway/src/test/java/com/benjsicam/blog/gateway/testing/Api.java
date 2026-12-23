package com.benjsicam.blog.gateway.testing;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Calls the gateway over HTTP as the web app does: JSON bodies, the CSRF header on a request that
 * changes data without one, and the cookies the gateway set (a browser of its own: {@link #copy()}
 * gives another with the same cookies).
 */
public final class Api {

    public static final String CSRF_HEADER = "x-csrf-protection";

    static final JsonMapper JSON = JsonMapper.builder().build();

    private static final HttpClient CLIENT =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private final String baseUrl;
    private final Map<String, String> cookies = new LinkedHashMap<>();

    public Api(int port) {
        this.baseUrl = "http://127.0.0.1:" + port;
    }

    /** Another browser, with the same cookies (as a stolen copy of them). */
    public Api copy() {
        return new Api(baseUrl, cookies);
    }

    private Api(String baseUrl, Map<String, String> cookies) {
        this.baseUrl = baseUrl;
        this.cookies.putAll(cookies);
    }

    public String baseUrl() {
        return baseUrl;
    }

    public Map<String, String> cookies() {
        return cookies;
    }

    public void clearCookies() {
        cookies.clear();
    }

    public Response get(String path) {
        return request("GET", path).send();
    }

    public Response post(String path, Object body) {
        return request("POST", path).json(body).send();
    }

    public Response patch(String path, Object body) {
        return request("PATCH", path).json(body).send();
    }

    public Response put(String path, Object body) {
        return request("PUT", path).json(body).send();
    }

    public Response delete(String path) {
        return request("DELETE", path).send();
    }

    public Request request(String method, String path) {
        return new Request(method, path);
    }

    /** A request being built. */
    public final class Request {

        private final String method;
        private final String path;
        private final List<String[]> query = new ArrayList<>();
        private final List<String[]> headers = new ArrayList<>();
        private String body;
        private boolean withCookies = true;

        private Request(String method, String path) {
            this.method = method;
            this.path = path;
        }

        /**
         * A query parameter, which may repeat: a map or list (a {@code where} or {@code orderBy})
         * is sent as JSON.
         */
        public Request query(String name, Object value) {
            String text =
                    value instanceof Map<?, ?> || value instanceof List<?>
                            ? JSON.writeValueAsString(value)
                            : String.valueOf(value);
            query.add(new String[] {name, text});
            return this;
        }

        public Request header(String name, String value) {
            headers.add(new String[] {name, value});
            return this;
        }

        public Request json(Object value) {
            if (value != null) {
                body = value instanceof String text ? text : JSON.writeValueAsString(value);
                header("content-type", "application/json");
            }
            return this;
        }

        /** A raw body, with its own content type. */
        public Request body(String contentType, String raw) {
            body = raw;
            return header("content-type", contentType);
        }

        public Request withoutCookies() {
            withCookies = false;
            return this;
        }

        public Response send() {
            HttpRequest.Builder builder =
                    HttpRequest.newBuilder(uri()).timeout(Duration.ofSeconds(30));
            boolean hasContentType =
                    headers.stream().anyMatch(header -> header[0].equalsIgnoreCase("content-type"));
            boolean hasCsrf =
                    headers.stream().anyMatch(header -> header[0].equalsIgnoreCase(CSRF_HEADER));
            if (body == null
                    && !method.equals("GET")
                    && !method.equals("OPTIONS")
                    && !hasContentType
                    && !hasCsrf) {
                builder.header(CSRF_HEADER, "1");
            }
            headers.forEach(header -> builder.header(header[0], header[1]));
            if (withCookies
                    && !cookies.isEmpty()
                    && headers.stream().noneMatch(h -> h[0].equalsIgnoreCase("cookie"))) {
                builder.header("cookie", cookieHeader());
            }
            builder.method(
                    method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body));
            try {
                HttpResponse<String> response =
                        CLIENT.send(builder.build(), BodyHandlers.ofString());
                Response result =
                        new Response(response.statusCode(), response.headers(), response.body());
                if (withCookies) {
                    keepCookies(result.setCookies());
                }
                return result;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }

        URI uri() {
            if (query.isEmpty()) {
                return URI.create(baseUrl + path);
            }
            String encoded =
                    query.stream()
                            .map(parameter -> encode(parameter[0]) + "=" + encode(parameter[1]))
                            .collect(Collectors.joining("&"));
            return URI.create(baseUrl + path + (path.contains("?") ? "&" : "?") + encoded);
        }
    }

    public String cookieHeader() {
        return cookies.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining("; "));
    }

    private void keepCookies(List<String> setCookies) {
        for (String setCookie : setCookies) {
            String pair = setCookie.split(";", 2)[0];
            String name = pair.substring(0, pair.indexOf('='));
            String value = pair.substring(pair.indexOf('=') + 1);
            if (value.isEmpty() || setCookie.toLowerCase().contains("max-age=0")) {
                cookies.remove(name);
            } else {
                cookies.put(name, value);
            }
        }
    }

    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** A response: its status, headers and body (as JSON when it is). */
    public record Response(int status, HttpHeaders headers, String text) {

        public JsonNode json() {
            return text == null || text.isEmpty() ? JSON.missingNode() : JSON.readTree(text);
        }

        public String header(String name) {
            return headers.firstValue(name).orElse(null);
        }

        public List<String> setCookies() {
            return headers.allValues("set-cookie");
        }

        /** The Set-Cookie header of a cookie. */
        public String setCookie(String name) {
            return setCookies().stream()
                    .filter(cookie -> cookie.startsWith(name + "="))
                    .findFirst()
                    .orElse(null);
        }
    }
}
