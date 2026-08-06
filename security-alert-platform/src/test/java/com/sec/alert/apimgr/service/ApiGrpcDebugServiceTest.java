package com.sec.alert.apimgr.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthCheckResponse;
import io.grpc.health.v1.HealthGrpc;
import io.grpc.protobuf.services.ProtoReflectionService;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ApiGrpcDebugServiceTest {
    private Server server;

    @AfterEach
    void stopServer() {
        if (server != null) server.shutdownNow();
    }

    @Test
    void resolvesProtoByReflectionAndInvokesUnaryMethod() throws Exception {
        server = ServerBuilder.forPort(0)
                .addService(new HealthGrpc.HealthImplBase() {
                    @Override
                    public void check(HealthCheckRequest request,
                                      StreamObserver<HealthCheckResponse> observer) {
                        observer.onNext(HealthCheckResponse.newBuilder()
                                .setStatus(HealthCheckResponse.ServingStatus.SERVING)
                                .build());
                        observer.onCompleted();
                    }
                })
                .addService(ProtoReflectionService.newInstance())
                .build()
                .start();

        Map<String, Object> result = new ApiGrpcDebugService(new ObjectMapper()).invoke(Map.of(
                "target", "127.0.0.1:" + server.getPort(),
                "method", "grpc.health.v1.Health/Check",
                "body", Map.of("service", ""),
                "plaintext", true,
                "timeoutMs", 5_000));

        assertThat(result.get("status")).isEqualTo("SUCCESS");
        assertThat(String.valueOf(result.get("response"))).contains("\"status\": \"SERVING\"");
        assertThat(result.get("inputType")).isEqualTo("grpc.health.v1.HealthCheckRequest");
    }
}
