package com.sec.alert.apimgr.adapter.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.apimgr.entity.ApiInterfaceEntity;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class HttpApiExecutorTest {
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    @Test
    void executesRuntimeOverrideWithDynamicValuesCookiesApiKeyAndContract() throws Exception {
        AtomicReference<String> method = new AtomicReference<>();
        AtomicReference<String> uri = new AtomicReference<>();
        AtomicReference<String> cookie = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/users", exchange -> {
            method.set(exchange.getRequestMethod());
            uri.set(exchange.getRequestURI().toString());
            cookie.set(exchange.getRequestHeaders().getFirst("Cookie"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(201, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();

        ObjectMapper mapper = new ObjectMapper();
        ApiInterfaceEntity api = new ApiInterfaceEntity();
        api.setRequestMethod("GET");
        api.setRequestUrl("https://unused.example");
        api.setAuthType("API_KEY");
        api.setAuthConfig(mapper.writeValueAsString(Map.of(
                "name", "api_key", "placement", "QUERY", "token", "secret")));
        api.setRequestParams("{}");
        api.setTimeout(5000);

        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("__globalCookiesEnabled", true);
        variables.put("__globalCookies", Map.of("shared", "global"));
        variables.put("__globalCookieDomains", Map.of("shared", "127.0.0.1"));
        Map<String, Object> runtime = new LinkedHashMap<>();
        runtime.put("__method", "POST");
        runtime.put("__url", "http://127.0.0.1:" + server.getAddress().getPort() + "/users");
        runtime.put("__query", Map.of("trace", "{{$uuid}}"));
        runtime.put("__cookies", Map.of("session", "local"));
        runtime.put("__bodyType", "JSON");
        runtime.put("__body", Map.of("sentAt", "{{$timestamp}}", "scriptValue", "{{scriptValue}}"));
        runtime.put("__preOperations", List.of(Map.of(
                "type", "SCRIPT", "enabled", true,
                "content", "pm.variables.set('scriptValue', 'prepared'); console.log('pre-script');")));
        runtime.put("__postOperations", List.of(Map.of(
                "type", "SCRIPT", "enabled", true,
                "content", "pm.test('status created', function(){ pm.expect(pm.response.code).to.equal(201); });")));
        runtime.put("__environment", Map.of("variables", variables));
        runtime.put("__contract", Map.of(
                "enabled", true,
                "expectedStatus", "2xx",
                "maxResponseTimeMs", 5000,
                "expectedContentType", "application/json"));

        HttpApiExecutor.HttpResult result = executor(mapper).execute(api, runtime);

        assertThat(result.statusCode()).isEqualTo(201);
        assertThat(method.get()).isEqualTo("POST");
        assertThat(uri.get()).startsWith("/users?").contains("api_key=secret").contains("trace=");
        assertThat(cookie.get()).contains("shared=global").contains("session=local");
        assertThat(body.get()).contains("\"sentAt\":\"").contains("\"scriptValue\":\"prepared\"")
                .doesNotContain("{{$timestamp}}");
        assertThat(result.assertions()).hasSize(4).allMatch(item -> Boolean.TRUE.equals(item.get("passed")));
        assertThat(result.operationResults()).hasSize(2)
                .allMatch(item -> "SUCCESS".equals(item.get("status")));
    }

    @Test
    void obtainsAndUsesOAuth2ClientCredentialsToken() throws Exception {
        AtomicReference<String> authorization = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", exchange -> {
            byte[] response = "{\"access_token\":\"auto-token\",\"expires_in\":300}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.createContext("/secured", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] response = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();

        ObjectMapper mapper = new ObjectMapper();
        ApiInterfaceEntity api = new ApiInterfaceEntity();
        api.setRequestMethod("GET");
        api.setRequestUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/secured");
        api.setAuthType("OAUTH2");
        api.setAuthConfig(mapper.writeValueAsString(Map.of(
                "tokenUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/token",
                "grantType", "client_credentials",
                "clientId", "client",
                "clientSecret", "secret",
                "clientAuth", "BODY")));
        api.setRequestParams("{}");
        api.setTimeout(5000);

        HttpApiExecutor.HttpResult result = executor(mapper).execute(api, Map.of());

        assertThat(result.statusCode()).isEqualTo(200);
        assertThat(authorization.get()).isEqualTo("Bearer auto-token");
    }

    private HttpApiExecutor executor(ObjectMapper mapper) {
        return new HttpApiExecutor(mapper,
                new ApiDebugScriptExecutor(mapper), new ApiDebugDatabaseExecutor());
    }
}
