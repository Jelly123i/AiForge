package com.sec.alert.apimgr.service;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class ApiProtocolDebugServiceTest {
    @Test
    void connectsSendsAndReceivesWebSocketText() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            CompletableFuture<Void> echoServer = CompletableFuture.runAsync(() -> serveEcho(server));
            ApiProtocolDebugService service = new ApiProtocolDebugService();
            try {
                Map<String, Object> connected = service.connectWebSocket(Map.of(
                        "url", "ws://127.0.0.1:" + server.getLocalPort() + "/echo",
                        "headers", Map.of("X-Debug-Test", "true")));
                String sessionId = String.valueOf(connected.get("sessionId"));
                service.sendWebSocket(sessionId, Map.of("type", "TEXT", "content", "hello"));

                Map<String, Object> messages = Map.of();
                for (int attempt = 0; attempt < 20; attempt++) {
                    messages = service.webSocketMessages(sessionId, 0);
                    List<?> values = (List<?>) messages.get("messages");
                    if (values.stream().anyMatch(value -> String.valueOf(value).contains("hello")
                            && String.valueOf(value).contains("IN"))) break;
                    Thread.sleep(50);
                }

                assertThat((List<?>) messages.get("messages"))
                        .anyMatch(value -> String.valueOf(value).contains("hello")
                                && String.valueOf(value).contains("OUT"))
                        .anyMatch(value -> String.valueOf(value).contains("hello")
                                && String.valueOf(value).contains("IN"));
            } finally {
                service.closeAll();
            }
            echoServer.get(3, TimeUnit.SECONDS);
        }
    }

    private void serveEcho(ServerSocket server) {
        try (Socket socket = server.accept()) {
            InputStream input = socket.getInputStream();
            OutputStream output = socket.getOutputStream();
            String headers = readHeaders(input);
            String key = headers.lines()
                    .filter(line -> line.toLowerCase().startsWith("sec-websocket-key:"))
                    .map(line -> line.substring(line.indexOf(':') + 1).trim())
                    .findFirst().orElseThrow();
            String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                    .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11")
                            .getBytes(StandardCharsets.US_ASCII)));
            output.write(("HTTP/1.1 101 Switching Protocols\r\n"
                    + "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            output.flush();

            int first = input.read();
            int second = input.read();
            if (first < 0 || second < 0) return;
            int length = second & 0x7f;
            if (length == 126) length = (input.read() << 8) | input.read();
            byte[] mask = input.readNBytes(4);
            byte[] payload = input.readNBytes(length);
            for (int index = 0; index < payload.length; index++) {
                payload[index] = (byte) (payload[index] ^ mask[index % 4]);
            }
            output.write(0x81);
            output.write(payload.length);
            output.write(payload);
            output.flush();
            Thread.sleep(150);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String readHeaders(InputStream input) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int current;
        while ((current = input.read()) >= 0) {
            bytes.write(current);
            byte[] value = bytes.toByteArray();
            int size = value.length;
            if (size >= 4 && value[size - 4] == '\r' && value[size - 3] == '\n'
                    && value[size - 2] == '\r' && value[size - 1] == '\n') break;
        }
        return bytes.toString(StandardCharsets.US_ASCII);
    }
}
