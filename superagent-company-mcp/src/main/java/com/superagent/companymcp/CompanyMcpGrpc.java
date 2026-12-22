package com.superagent.companymcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.protobuf.ByteString;
import com.google.protobuf.DescriptorProtos;
import com.google.protobuf.Descriptors;
import com.google.protobuf.DynamicMessage;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.util.JsonFormat;
import com.superagent.core.companymcp.CompanyMcpOperation;
import com.superagent.core.companymcp.CompanyMcpSystem;
import com.superagent.core.net.EgressDeniedException;
import com.superagent.core.net.EgressGuard;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientInterceptors;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.protobuf.ProtoUtils;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * gRPC systems (docs/superagent-company-mcp.html §16.3): an operation is one unary RPC ({@code method=RPC},
 * {@code path=/package.Service/Method}); arguments use the protobuf JSON mapping; auth goes in call metadata; timeout
 * and result-size limits match HTTP. The service's descriptors come from a {@code FileDescriptorSet} (base64, as
 * {@code protoc --descriptor_set_out} or the server's reflection service produces) stored in
 * {@code configJson.grpc.descriptor}.
 */
final class CompanyMcpGrpc {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Object COMPLETED = new Object();

    record Target(String host, int port, boolean tls) {
    }

    record Result(String text) {
    }

    /** What reflection found: the service names the server exposes and a descriptor set holding the wanted ones. */
    record Reflection(List<String> services, String descriptorBase64) {
    }

    static final class Failure extends RuntimeException {
        Failure(String message) {
            super(message);
        }
    }

    private CompanyMcpGrpc() {
    }

    static Target target(CompanyMcpSystem system) {
        URI uri;
        try {
            uri = new URI(system.baseUrl() == null ? "" : system.baseUrl().strip());
        } catch (Exception e) {
            throw new Failure("gRPC 系统地址不合法");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("grpc") && !scheme.equals("grpcs")) {
            throw new Failure("gRPC 系统地址需以 grpc:// 或 grpcs:// 开头");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new Failure("系统地址里没有主机名");
        }
        boolean tls = scheme.equals("grpcs");
        int port = uri.getPort() == -1 ? (tls ? 443 : 80) : uri.getPort();
        if (port <= 0 || port > 65535) {
            throw new Failure("系统地址里的端口不合法");
        }
        return new Target(host, port, tls);
    }

    /** Egress, host whitelist and TLS requirements for the target, same policy as HTTP systems. */
    static void checkNetwork(CompanyMcpSystem system) {
        Target t = target(system);
        JsonNode cfg = parse(system.configJson());
        boolean allowPrivate = cfg != null && cfg.path("allowPrivate").asBoolean(false);
        if (!allowPrivate && !t.tls()) {
            throw new Failure("gRPC 地址必须使用 grpcs://（TLS），或在配置里设置 allowPrivate");
        }
        try {
            (allowPrivate ? EgressGuard.ANY : EgressGuard.PUBLIC_ONLY).check("https://" + t.host() + "/");
        } catch (EgressDeniedException e) {
            throw new Failure("不允许访问这个地址：" + e.getMessage());
        }
        checkHostWhitelist(cfg, t.host());
    }

    static void checkHostWhitelist(JsonNode cfg, String host) {
        JsonNode list = cfg == null ? null : cfg.path("hostWhitelist");
        if (list == null || !list.isArray() || list.isEmpty()) {
            return;
        }
        String h = host == null ? "" : host.toLowerCase(Locale.ROOT);
        for (JsonNode entry : list) {
            String e = entry.asText("").strip().toLowerCase(Locale.ROOT);
            if (e.startsWith(".")) {
                e = e.substring(1);
            }
            if (!e.isEmpty() && (h.equals(e) || h.endsWith("." + e))) {
                return;
            }
        }
        throw new Failure("主机不在白名单内：" + h);
    }

    static Result invoke(CompanyMcpSystem system, CompanyMcpOperation op, JsonNode args, Map<String, String> headers,
                         long timeoutMs, long maxBytes) {
        JsonNode cfg = parse(system.configJson());
        JsonNode grpc = cfg == null ? null : cfg.path("grpc");
        String descriptor = grpc == null ? "" : grpc.path("descriptor").asText("");
        Map<String, Descriptors.FileDescriptor> files = descriptors(descriptor);
        Descriptors.MethodDescriptor dm = method(files, op.path());
        if (dm.isClientStreaming() || dm.isServerStreaming()) {
            throw new Failure("只支持一元 gRPC 方法：" + op.path());
        }
        MethodDescriptor<DynamicMessage, DynamicMessage> md = MethodDescriptor
                .<DynamicMessage, DynamicMessage>newBuilder()
                .setType(MethodDescriptor.MethodType.UNARY)
                .setFullMethodName(dm.getService().getFullName() + "/" + dm.getName())
                .setRequestMarshaller(ProtoUtils.marshaller(DynamicMessage.getDefaultInstance(dm.getInputType())))
                .setResponseMarshaller(ProtoUtils.marshaller(DynamicMessage.getDefaultInstance(dm.getOutputType())))
                .build();
        DynamicMessage.Builder request = DynamicMessage.newBuilder(dm.getInputType());
        try {
            JsonFormat.parser().merge(JSON.writeValueAsString(args == null ? JSON.createObjectNode() : args),
                    request);
        } catch (Exception e) {
            throw new Failure("参数不符合 protobuf JSON 映射：" + firstLine(e.getMessage()));
        }
        Target t = target(system);
        ManagedChannel channel = channel(t);
        try {
            Metadata metadata = new Metadata();
            headers.forEach((k, v) -> {
                if (v != null && k != null && !k.isBlank()) {
                    String header = k.toLowerCase(Locale.ROOT);
                    Metadata.Key<String> key;
                    try {
                        key = Metadata.Key.of(header, Metadata.ASCII_STRING_MARSHALLER);
                    } catch (IllegalArgumentException e) {
                        throw new Failure("gRPC metadata 名称不合法：" + k);
                    }
                    metadata.put(key, v);
                }
            });
            Channel attached = ClientInterceptors.intercept(channel,
                    MetadataUtils.newAttachHeadersInterceptor(metadata));
            DynamicMessage response = ClientCalls.blockingUnaryCall(attached, md,
                    CallOptions.DEFAULT.withDeadlineAfter(Math.max(1, timeoutMs), TimeUnit.MILLISECONDS),
                    request.build());
            String text;
            try {
                text = JsonFormat.printer().print(response);
            } catch (InvalidProtocolBufferException e) {
                throw new Failure("gRPC 返回无法转为 JSON");
            }
            return new Result(clip(text, maxBytes));
        } catch (StatusRuntimeException e) {
            Status s = e.getStatus();
            if (s.getCode() == Status.Code.DEADLINE_EXCEEDED) {
                throw new Failure("请求超时");
            }
            String desc = s.getDescription() == null ? "" : "：" + firstLine(s.getDescription());
            throw new Failure("gRPC " + s.getCode().name() + desc);
        } finally {
            channel.shutdownNow();
        }
    }

    /** Opens a channel to the target and waits briefly for it to become ready (the "test connection" probe). */
    static void ping(CompanyMcpSystem system, long timeoutMs) {
        checkNetwork(system);
        Target t = target(system);
        ManagedChannel channel = channel(t);
        try {
            channel.getState(true); // starts connecting
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(1, timeoutMs));
            io.grpc.ConnectivityState state;
            do {
                state = channel.getState(false);
                if (state == io.grpc.ConnectivityState.READY) {
                    return;
                }
                if (state == io.grpc.ConnectivityState.TRANSIENT_FAILURE
                        || state == io.grpc.ConnectivityState.SHUTDOWN) {
                    throw new Failure("连接失败");
                }
                Thread.sleep(50);
            } while (System.nanoTime() < deadline);
            throw new Failure("连接超时");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure("测试连接被中断");
        } finally {
            channel.shutdownNow();
        }
    }

    static void validateDescriptor(String descriptorBase64) {
        descriptors(descriptorBase64);
    }

    /**
     * Asks the server's reflection service for its service list and the descriptors of {@code service} (all services
     * when blank); tries reflection v1 first and falls back to v1alpha.
     */
    static Reflection reflect(CompanyMcpSystem system, String service) {
        checkNetwork(system);
        Target t = target(system);
        ManagedChannel channel = channel(t);
        try {
            try {
                return reflectV1(channel, service);
            } catch (StatusRuntimeException e) {
                if (e.getStatus().getCode() != Status.Code.UNIMPLEMENTED) {
                    throw e;
                }
                return reflectV1Alpha(channel, service);
            }
        } catch (StatusRuntimeException e) {
            Status s = e.getStatus();
            throw new Failure("gRPC 反射失败：" + s.getCode().name()
                    + (s.getDescription() == null ? "" : "：" + firstLine(s.getDescription())));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure("拉取描述符被中断");
        } finally {
            channel.shutdownNow();
        }
    }

    private static ManagedChannel channel(Target t) {
        NettyChannelBuilder builder = NettyChannelBuilder.forAddress(t.host(), t.port());
        if (t.tls()) {
            builder.useTransportSecurity();
        } else {
            builder.usePlaintext();
        }
        return builder.build();
    }

    // --- descriptors ---

    static Map<String, Descriptors.FileDescriptor> descriptors(String descriptorBase64) {
        if (descriptorBase64 == null || descriptorBase64.isBlank()) {
            throw new Failure("系统还没有配置 gRPC 描述符（configJson.grpc.descriptor）");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(descriptorBase64.replaceAll("\\s+", ""));
        } catch (IllegalArgumentException e) {
            throw new Failure("gRPC 描述符不是合法的 base64");
        }
        DescriptorProtos.FileDescriptorSet set;
        try {
            set = DescriptorProtos.FileDescriptorSet.parseFrom(bytes);
        } catch (InvalidProtocolBufferException e) {
            throw new Failure("gRPC 描述符解析失败（需要 protoc 导出的 FileDescriptorSet）");
        }
        if (set.getFileCount() == 0) {
            throw new Failure("gRPC 描述符里没有文件");
        }
        Map<String, DescriptorProtos.FileDescriptorProto> protos = new LinkedHashMap<>();
        for (DescriptorProtos.FileDescriptorProto f : set.getFileList()) {
            protos.put(f.getName(), f);
        }
        Map<String, Descriptors.FileDescriptor> built = new LinkedHashMap<>();
        for (String name : protos.keySet()) {
            build(name, protos, built, new LinkedHashSet<>());
        }
        return built;
    }

    private static Descriptors.FileDescriptor build(String name,
            Map<String, DescriptorProtos.FileDescriptorProto> protos,
            Map<String, Descriptors.FileDescriptor> built, Set<String> visiting) {
        Descriptors.FileDescriptor done = built.get(name);
        if (done != null) {
            return done;
        }
        DescriptorProtos.FileDescriptorProto proto = protos.get(name);
        if (proto == null) {
            throw new Failure("gRPC 描述符缺少依赖：" + name);
        }
        if (!visiting.add(name)) {
            throw new Failure("gRPC 描述符依赖成环：" + name);
        }
        List<Descriptors.FileDescriptor> deps = new ArrayList<>();
        for (String dep : proto.getDependencyList()) {
            deps.add(build(dep, protos, built, visiting));
        }
        try {
            Descriptors.FileDescriptor fd = Descriptors.FileDescriptor.buildFrom(proto,
                    deps.toArray(new Descriptors.FileDescriptor[0]));
            built.put(name, fd);
            return fd;
        } catch (Descriptors.DescriptorValidationException e) {
            throw new Failure("gRPC 描述符构建失败：" + firstLine(e.getMessage()));
        } finally {
            visiting.remove(name);
        }
    }

    private static Descriptors.MethodDescriptor method(Map<String, Descriptors.FileDescriptor> files, String path) {
        String p = path == null ? "" : path.strip();
        int slash = p.lastIndexOf('/');
        if (!p.startsWith("/") || slash <= 0 || slash == p.length() - 1) {
            throw new Failure("gRPC 操作路径应为 /包.Service/方法");
        }
        String serviceName = p.substring(1, slash);
        String methodName = p.substring(slash + 1);
        for (Descriptors.FileDescriptor fd : files.values()) {
            for (Descriptors.ServiceDescriptor svc : fd.getServices()) {
                if (svc.getFullName().equals(serviceName)) {
                    Descriptors.MethodDescriptor m = svc.findMethodByName(methodName);
                    if (m == null) {
                        throw new Failure("gRPC 方法不存在：" + p);
                    }
                    return m;
                }
            }
        }
        throw new Failure("gRPC 服务不存在：" + serviceName);
    }

    // --- server reflection ---

    private static io.grpc.reflection.v1.ServerReflectionResponse awaitV1(BlockingQueue<Object> queue)
            throws InterruptedException {
        Object o = queue.poll(15, TimeUnit.SECONDS);
        if (o == null) {
            throw new Failure("gRPC 反射超时");
        }
        if (o == COMPLETED) {
            throw new Failure("gRPC 反射连接已关闭");
        }
        if (o instanceof RuntimeException r) {
            throw r;
        }
        if (o instanceof Throwable t) {
            throw new Failure("gRPC 反射失败：" + firstLine(t.getMessage()));
        }
        if (!(o instanceof io.grpc.reflection.v1.ServerReflectionResponse r)) {
            throw new Failure("gRPC 反射返回了意外的消息");
        }
        return r;
    }

    private static io.grpc.reflection.v1alpha.ServerReflectionResponse awaitV1Alpha(BlockingQueue<Object> queue)
            throws InterruptedException {
        Object o = queue.poll(15, TimeUnit.SECONDS);
        if (o == null) {
            throw new Failure("gRPC 反射超时");
        }
        if (o == COMPLETED) {
            throw new Failure("gRPC 反射连接已关闭");
        }
        if (o instanceof RuntimeException r) {
            throw r;
        }
        if (o instanceof Throwable t) {
            throw new Failure("gRPC 反射失败：" + firstLine(t.getMessage()));
        }
        if (!(o instanceof io.grpc.reflection.v1alpha.ServerReflectionResponse r)) {
            throw new Failure("gRPC 反射返回了意外的消息");
        }
        return r;
    }

    private static Reflection reflectV1(Channel channel, String service) throws InterruptedException {
        BlockingQueue<Object> queue = new LinkedBlockingQueue<>();
        StreamObserver<io.grpc.reflection.v1.ServerReflectionRequest> requests =
                io.grpc.reflection.v1.ServerReflectionGrpc.newStub(channel)
                        .serverReflectionInfo(new StreamObserver<>() {
                            @Override public void onNext(io.grpc.reflection.v1.ServerReflectionResponse r) {
                                queue.offer(r);
                            }

                            @Override public void onError(Throwable t) {
                                queue.offer(t);
                            }

                            @Override public void onCompleted() {
                                queue.offer(COMPLETED);
                            }
                        });
        try {
            requests.onNext(io.grpc.reflection.v1.ServerReflectionRequest.newBuilder().setListServices("").build());
            io.grpc.reflection.v1.ServerReflectionResponse list = awaitV1(queue);
            if (list.hasErrorResponse()) {
                throw new Failure("gRPC 反射：" + list.getErrorResponse().getErrorMessage());
            }
            List<String> services = list.getListServicesResponse().getServiceList().stream()
                    .map(io.grpc.reflection.v1.ServiceResponse::getName).toList();
            List<String> wanted = service == null || service.isBlank() ? services : List.of(service.strip());
            if (wanted.isEmpty()) {
                throw new Failure("gRPC 服务没有暴露可反射的服务");
            }
            Map<String, DescriptorProtos.FileDescriptorProto> files = new LinkedHashMap<>();
            for (String s : wanted) {
                requests.onNext(io.grpc.reflection.v1.ServerReflectionRequest.newBuilder()
                        .setFileContainingSymbol(s).build());
                io.grpc.reflection.v1.ServerReflectionResponse resp = awaitV1(queue);
                if (resp.hasErrorResponse()) {
                    throw new Failure("gRPC 反射：" + resp.getErrorResponse().getErrorMessage());
                }
                for (ByteString b : resp.getFileDescriptorResponse().getFileDescriptorProtoList()) {
                    collect(b, files);
                }
            }
            return new Reflection(services, encode(files.values()));
        } finally {
            try {
                requests.onCompleted();
            } catch (RuntimeException ignored) {
                // the stream may already be closed
            }
        }
    }

    private static Reflection reflectV1Alpha(Channel channel, String service) throws InterruptedException {
        BlockingQueue<Object> queue = new LinkedBlockingQueue<>();
        StreamObserver<io.grpc.reflection.v1alpha.ServerReflectionRequest> requests =
                io.grpc.reflection.v1alpha.ServerReflectionGrpc.newStub(channel)
                        .serverReflectionInfo(new StreamObserver<>() {
                            @Override
                            public void onNext(io.grpc.reflection.v1alpha.ServerReflectionResponse r) {
                                queue.offer(r);
                            }

                            @Override public void onError(Throwable t) {
                                queue.offer(t);
                            }

                            @Override public void onCompleted() {
                                queue.offer(COMPLETED);
                            }
                        });
        try {
            requests.onNext(io.grpc.reflection.v1alpha.ServerReflectionRequest.newBuilder().setListServices("")
                    .build());
            io.grpc.reflection.v1alpha.ServerReflectionResponse list = awaitV1Alpha(queue);
            if (list.hasErrorResponse()) {
                throw new Failure("gRPC 反射：" + list.getErrorResponse().getErrorMessage());
            }
            List<String> services = list.getListServicesResponse().getServiceList().stream()
                    .map(io.grpc.reflection.v1alpha.ServiceResponse::getName).toList();
            List<String> wanted = service == null || service.isBlank() ? services : List.of(service.strip());
            if (wanted.isEmpty()) {
                throw new Failure("gRPC 服务没有暴露可反射的服务");
            }
            Map<String, DescriptorProtos.FileDescriptorProto> files = new LinkedHashMap<>();
            for (String s : wanted) {
                requests.onNext(io.grpc.reflection.v1alpha.ServerReflectionRequest.newBuilder()
                        .setFileContainingSymbol(s).build());
                io.grpc.reflection.v1alpha.ServerReflectionResponse resp = awaitV1Alpha(queue);
                if (resp.hasErrorResponse()) {
                    throw new Failure("gRPC 反射：" + resp.getErrorResponse().getErrorMessage());
                }
                for (ByteString b : resp.getFileDescriptorResponse().getFileDescriptorProtoList()) {
                    collect(b, files);
                }
            }
            return new Reflection(services, encode(files.values()));
        } finally {
            try {
                requests.onCompleted();
            } catch (RuntimeException ignored) {
                // the stream may already be closed
            }
        }
    }

    private static void collect(ByteString bytes, Map<String, DescriptorProtos.FileDescriptorProto> files) {
        try {
            DescriptorProtos.FileDescriptorProto fp = DescriptorProtos.FileDescriptorProto.parseFrom(bytes);
            files.putIfAbsent(fp.getName(), fp);
        } catch (InvalidProtocolBufferException e) {
            throw new Failure("gRPC 反射返回的描述符无法解析");
        }
    }

    private static String encode(Iterable<DescriptorProtos.FileDescriptorProto> files) {
        DescriptorProtos.FileDescriptorSet.Builder set = DescriptorProtos.FileDescriptorSet.newBuilder();
        files.forEach(set::addFile);
        return Base64.getEncoder().encodeToString(set.build().toByteArray());
    }

    // --- helpers ---

    private static JsonNode parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JSON.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    private static String clip(String text, long maxBytes) {
        if (text == null) {
            return "{}";
        }
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxBytes) {
            return text;
        }
        int len = (int) Math.max(0, maxBytes);
        while (len > 0 && (bytes[len] & 0xC0) == 0x80) {
            len--; // do not cut a UTF-8 character in half
        }
        return new String(bytes, 0, len, StandardCharsets.UTF_8) + "\n…（结果过长，已截断）";
    }

    static String firstLine(String message) {
        if (message == null) {
            return "";
        }
        String m = message.strip();
        int nl = m.indexOf('\n');
        if (nl >= 0) {
            m = m.substring(0, nl);
        }
        return m.length() > 300 ? m.substring(0, 300) : m;
    }
}
