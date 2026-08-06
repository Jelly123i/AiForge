package com.sec.alert.apimgr.service;

import com.sec.alert.core.common.BusinessException;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@Service
@RequiredArgsConstructor
public class ApiProtocolDebugService {
    private static final int MAX_MESSAGES = 1_000;
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

    public Map<String, Object> connectWebSocket(Map<String, Object> request) {
        String url = text(request.get("url")).trim();
        if (!url.startsWith("ws://") && !url.startsWith("wss://")) {
            throw new BusinessException(400, "WebSocket 地址必须以 ws:// 或 wss:// 开头");
        }
        String id = UUID.randomUUID().toString();
        WebSocketSession session = new WebSocketSession(id, url);
        try {
            WebSocket.Builder builder = client.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10));
            if (request.get("headers") instanceof Map<?, ?> headers) {
                headers.forEach((name, value) -> {
                    if (StringUtils.hasText(text(name)) && value != null) {
                        builder.header(text(name), text(value));
                    }
                });
            }
            WebSocket socket = builder.buildAsync(URI.create(url), session.listener()).get(12, TimeUnit.SECONDS);
            session.socket = socket;
            sessions.put(id, session);
            session.add("SYSTEM", "CONNECTED", "已连接 " + url);
            return Map.of("sessionId", id, "status", "CONNECTED", "url", url);
        } catch (Exception e) {
            throw new BusinessException(400, "WebSocket 连接失败: " + rootMessage(e));
        }
    }

    public Map<String, Object> sendWebSocket(String sessionId, Map<String, Object> request) {
        WebSocketSession session = requireSession(sessionId);
        if (session.socket == null || session.socket.isOutputClosed()) {
            throw new BusinessException(400, "WebSocket 会话已关闭");
        }
        String type = text(request.getOrDefault("type", "TEXT")).toUpperCase();
        String content = text(request.get("content"));
        try {
            if ("BINARY".equals(type)) {
                byte[] bytes = Base64.getDecoder().decode(content);
                session.socket.sendBinary(ByteBuffer.wrap(bytes), true).get(10, TimeUnit.SECONDS);
                session.add("OUT", "BINARY", content);
            } else {
                session.socket.sendText(content, true).get(10, TimeUnit.SECONDS);
                session.add("OUT", "TEXT", content);
            }
            return Map.of("status", "SENT");
        } catch (Exception e) {
            throw new BusinessException(400, "WebSocket 消息发送失败: " + rootMessage(e));
        }
    }

    public Map<String, Object> webSocketMessages(String sessionId, long after) {
        WebSocketSession session = requireSession(sessionId);
        List<Map<String, Object>> messages = session.messages.stream()
                .filter(message -> Long.parseLong(String.valueOf(message.get("id"))) > after)
                .toList();
        String status = session.socket == null || session.socket.isOutputClosed() ? "CLOSED" : "CONNECTED";
        return Map.of("sessionId", sessionId, "status", status, "messages", messages);
    }

    public void closeWebSocket(String sessionId) {
        WebSocketSession session = sessions.remove(sessionId);
        if (session == null) return;
        try {
            if (session.socket != null) session.socket.sendClose(1000, "Client closed").join();
        } catch (Exception ignored) {
            if (session.socket != null) session.socket.abort();
        }
    }

    private WebSocketSession requireSession(String sessionId) {
        WebSocketSession session = sessions.get(sessionId);
        if (session == null) throw new BusinessException(404, "WebSocket 会话不存在或已过期");
        return session;
    }

    @PreDestroy
    public void closeAll() {
        new ArrayList<>(sessions.keySet()).forEach(this::closeWebSocket);
    }

    private String rootMessage(Exception exception) {
        Throwable current = exception;
        while (current.getCause() != null) current = current.getCause();
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    private String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static final class WebSocketSession {
        private final String id;
        private final String url;
        private final AtomicLong sequence = new AtomicLong();
        private final CopyOnWriteArrayList<Map<String, Object>> messages = new CopyOnWriteArrayList<>();
        private final StringBuilder textBuffer = new StringBuilder();
        private final ByteArrayOutputStream binaryBuffer = new ByteArrayOutputStream();
        private volatile WebSocket socket;

        private WebSocketSession(String id, String url) {
            this.id = id;
            this.url = url;
        }

        private WebSocket.Listener listener() {
            return new WebSocket.Listener() {
                @Override
                public void onOpen(WebSocket webSocket) {
                    socket = webSocket;
                    webSocket.request(1);
                }

                @Override
                public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                    synchronized (textBuffer) {
                        textBuffer.append(data);
                        if (last) {
                            add("IN", "TEXT", textBuffer.toString());
                            textBuffer.setLength(0);
                        }
                    }
                    webSocket.request(1);
                    return null;
                }

                @Override
                public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
                    synchronized (binaryBuffer) {
                        byte[] bytes = new byte[data.remaining()];
                        data.get(bytes);
                        binaryBuffer.writeBytes(bytes);
                        if (last) {
                            add("IN", "BINARY", Base64.getEncoder().encodeToString(binaryBuffer.toByteArray()));
                            binaryBuffer.reset();
                        }
                    }
                    webSocket.request(1);
                    return null;
                }

                @Override
                public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                    add("SYSTEM", "CLOSED", statusCode + " " + reason);
                    return null;
                }

                @Override
                public void onError(WebSocket webSocket, Throwable error) {
                    add("SYSTEM", "ERROR", error.getMessage() == null
                            ? error.getClass().getSimpleName() : error.getMessage());
                }
            };
        }

        private void add(String direction, String type, String content) {
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("id", sequence.incrementAndGet());
            message.put("time", Instant.now().toString());
            message.put("direction", direction);
            message.put("type", type);
            message.put("content", content);
            message.put("url", url);
            messages.add(message);
            while (messages.size() > MAX_MESSAGES) messages.removeFirst();
        }
    }
}
