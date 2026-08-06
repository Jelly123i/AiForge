package com.sec.alert.apimgr.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.protobuf.DescriptorProtos.FileDescriptorProto;
import com.google.protobuf.Descriptors;
import com.google.protobuf.DynamicMessage;
import com.google.protobuf.util.JsonFormat;
import com.sec.alert.core.common.BusinessException;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientInterceptors;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.protobuf.ProtoUtils;
import io.grpc.reflection.v1alpha.ServerReflectionGrpc;
import io.grpc.reflection.v1alpha.ServerReflectionRequest;
import io.grpc.reflection.v1alpha.ServerReflectionResponse;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

@Service
@RequiredArgsConstructor
public class ApiGrpcDebugService {
    private final ObjectMapper objectMapper;

    public Map<String, Object> invoke(Map<String, Object> request) {
        String target = text(request.get("target")).trim()
                .replaceFirst("^https?://", "");
        String fullMethod = text(request.get("method")).trim();
        String requestJson = json(request.getOrDefault("body", Map.of()));
        boolean plaintext = Boolean.parseBoolean(text(request.getOrDefault("plaintext", true)));
        int timeoutMs = parseTimeout(request.get("timeoutMs"));
        if (!StringUtils.hasText(target) || !target.contains(":")) {
            throw new BusinessException(400, "gRPC 目标地址格式应为 host:port");
        }
        if (!StringUtils.hasText(fullMethod) || !fullMethod.contains("/")) {
            throw new BusinessException(400, "gRPC 方法格式应为 package.Service/Method");
        }
        ManagedChannelBuilder<?> channelBuilder = ManagedChannelBuilder.forTarget(target);
        if (plaintext) channelBuilder.usePlaintext();
        ManagedChannel channel = channelBuilder.build();
        long started = System.nanoTime();
        try {
            String serviceName = fullMethod.substring(0, fullMethod.indexOf('/'));
            String methodName = fullMethod.substring(fullMethod.indexOf('/') + 1);
            Descriptors.ServiceDescriptor service = resolveService(channel, serviceName, timeoutMs);
            Descriptors.MethodDescriptor protoMethod = service.findMethodByName(methodName);
            if (protoMethod == null) throw new BusinessException(404, "gRPC 服务中不存在方法 " + methodName);
            if (protoMethod.isClientStreaming() || protoMethod.isServerStreaming()) {
                throw new BusinessException(400, "当前界面仅支持 gRPC Unary 调用，流式会话框架已保留");
            }
            DynamicMessage.Builder requestBuilder = DynamicMessage.newBuilder(protoMethod.getInputType());
            JsonFormat.parser().ignoringUnknownFields().merge(requestJson, requestBuilder);
            MethodDescriptor<DynamicMessage, DynamicMessage> grpcMethod =
                    MethodDescriptor.<DynamicMessage, DynamicMessage>newBuilder()
                            .setType(MethodDescriptor.MethodType.UNARY)
                            .setFullMethodName(MethodDescriptor.generateFullMethodName(
                                    service.getFullName(), protoMethod.getName()))
                            .setRequestMarshaller(ProtoUtils.marshaller(
                                    DynamicMessage.getDefaultInstance(protoMethod.getInputType())))
                            .setResponseMarshaller(ProtoUtils.marshaller(
                                    DynamicMessage.getDefaultInstance(protoMethod.getOutputType())))
                            .build();
            Channel callChannel = attachMetadata(channel, request.get("metadata"));
            DynamicMessage response = ClientCalls.blockingUnaryCall(
                    callChannel, grpcMethod,
                    CallOptions.DEFAULT.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS),
                    requestBuilder.build());
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("status", "SUCCESS");
            result.put("target", target);
            result.put("method", fullMethod);
            result.put("response", JsonFormat.printer().includingDefaultValueFields().print(response));
            result.put("costTime", (System.nanoTime() - started) / 1_000_000);
            result.put("inputType", protoMethod.getInputType().getFullName());
            result.put("outputType", protoMethod.getOutputType().getFullName());
            return result;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(400, "gRPC 调用失败: " + rootMessage(e));
        } finally {
            channel.shutdownNow();
        }
    }

    private Descriptors.ServiceDescriptor resolveService(
            ManagedChannel channel, String serviceName, int timeoutMs) throws Exception {
        ServerReflectionResponse response = reflectionResponse(channel,
                ServerReflectionRequest.newBuilder().setFileContainingSymbol(serviceName).build(), timeoutMs);
        if (response.hasErrorResponse()) {
            throw new BusinessException(400, "gRPC Reflection 失败: "
                    + response.getErrorResponse().getErrorMessage());
        }
        List<FileDescriptorProto> protos = new ArrayList<>();
        for (var bytes : response.getFileDescriptorResponse().getFileDescriptorProtoList()) {
            protos.add(FileDescriptorProto.parseFrom(bytes));
        }
        Map<String, Descriptors.FileDescriptor> built = buildDescriptors(protos);
        return built.values().stream()
                .map(file -> file.findServiceByName(simpleName(serviceName)))
                .filter(service -> service != null && service.getFullName().equals(serviceName))
                .findFirst()
                .orElseThrow(() -> new BusinessException(404, "Reflection 响应中未找到服务 " + serviceName));
    }

    private ServerReflectionResponse reflectionResponse(
            ManagedChannel channel, ServerReflectionRequest request, int timeoutMs) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<ServerReflectionResponse> response = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        StreamObserver<ServerReflectionResponse> observer = new StreamObserver<>() {
            @Override public void onNext(ServerReflectionResponse value) { response.set(value); }
            @Override public void onError(Throwable throwable) { error.set(throwable); latch.countDown(); }
            @Override public void onCompleted() { latch.countDown(); }
        };
        StreamObserver<ServerReflectionRequest> requests =
                ServerReflectionGrpc.newStub(channel).serverReflectionInfo(observer);
        requests.onNext(request);
        requests.onCompleted();
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            throw new BusinessException(408, "gRPC Reflection 请求超时");
        }
        if (error.get() != null) throw new IllegalStateException(rootMessage(error.get()));
        if (response.get() == null) throw new IllegalStateException("gRPC Reflection 未返回数据");
        return response.get();
    }

    private Map<String, Descriptors.FileDescriptor> buildDescriptors(
            List<FileDescriptorProto> protos) throws Exception {
        Map<String, FileDescriptorProto> pending = new LinkedHashMap<>();
        protos.forEach(proto -> pending.put(proto.getName(), proto));
        Map<String, Descriptors.FileDescriptor> built = new LinkedHashMap<>();
        boolean progressed;
        do {
            progressed = false;
            for (FileDescriptorProto proto : new ArrayList<>(pending.values())) {
                if (!built.keySet().containsAll(proto.getDependencyList())) continue;
                Descriptors.FileDescriptor[] dependencies = proto.getDependencyList().stream()
                        .map(built::get).toArray(Descriptors.FileDescriptor[]::new);
                built.put(proto.getName(), Descriptors.FileDescriptor.buildFrom(proto, dependencies));
                pending.remove(proto.getName());
                progressed = true;
            }
        } while (progressed && !pending.isEmpty());
        if (!pending.isEmpty()) {
            throw new BusinessException(400, "无法解析 gRPC Proto 依赖: " + pending.keySet());
        }
        return built;
    }

    private Channel attachMetadata(ManagedChannel channel, Object value) {
        if (!(value instanceof Map<?, ?> values) || values.isEmpty()) return channel;
        Metadata metadata = new Metadata();
        values.forEach((name, item) -> {
            String normalized = text(name).trim().toLowerCase(Locale.ROOT);
            if (!StringUtils.hasText(normalized) || normalized.endsWith("-bin") || item == null) return;
            Metadata.Key<String> key = Metadata.Key.of(normalized, Metadata.ASCII_STRING_MARSHALLER);
            metadata.put(key, text(item));
        });
        return ClientInterceptors.intercept(channel, MetadataUtils.newAttachHeadersInterceptor(metadata));
    }

    private int parseTimeout(Object value) {
        try {
            return Math.max(1_000, Math.min(120_000, Integer.parseInt(text(value))));
        } catch (Exception ignored) {
            return 15_000;
        }
    }

    private String simpleName(String value) {
        int index = value.lastIndexOf('.');
        return index < 0 ? value : value.substring(index + 1);
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) current = current.getCause();
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    private String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private String json(Object value) {
        if (value instanceof String text) return text;
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new BusinessException(400, "gRPC 请求消息无法转换为 JSON");
        }
    }
}
