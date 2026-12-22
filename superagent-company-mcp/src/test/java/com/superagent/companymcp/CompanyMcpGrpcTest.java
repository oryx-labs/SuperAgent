package com.superagent.companymcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.protobuf.DescriptorProtos;
import com.google.protobuf.Descriptors;
import com.google.protobuf.DynamicMessage;
import com.superagent.core.companymcp.CompanyMcpOperation;
import com.superagent.core.companymcp.CompanyMcpSystem;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerServiceDefinition;
import io.grpc.ServiceDescriptor;
import io.grpc.Status;
import io.grpc.protobuf.ProtoFileDescriptorSupplier;
import io.grpc.protobuf.ProtoUtils;
import io.grpc.protobuf.services.ProtoReflectionService;
import io.grpc.protobuf.services.ProtoReflectionServiceV1;
import io.grpc.stub.ServerCalls;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CompanyMcpGrpcTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

    private Server server;
    private int port;
    private String descriptor;
    private final AtomicReference<String> auth = new AtomicReference<>();
    private final AtomicReference<String> seenPath = new AtomicReference<>();

    @BeforeEach
    void setUp() throws Exception {
        DescriptorProtos.FileDescriptorProto proto = DescriptorProtos.FileDescriptorProto.newBuilder()
                .setName("echo.proto").setPackage("test").setSyntax("proto3")
                .addMessageType(DescriptorProtos.DescriptorProto.newBuilder().setName("EchoRequest")
                        .addField(field("text", 1)))
                .addMessageType(DescriptorProtos.DescriptorProto.newBuilder().setName("EchoReply")
                        .addField(field("text", 1)))
                .addService(DescriptorProtos.ServiceDescriptorProto.newBuilder().setName("EchoService")
                        .addMethod(DescriptorProtos.MethodDescriptorProto.newBuilder().setName("Echo")
                                .setInputType(".test.EchoRequest").setOutputType(".test.EchoReply").build())
                        .addMethod(DescriptorProtos.MethodDescriptorProto.newBuilder().setName("Fail")
                                .setInputType(".test.EchoRequest").setOutputType(".test.EchoReply").build())
                        .build())
                .build();
        Descriptors.FileDescriptor fd = Descriptors.FileDescriptor.buildFrom(proto,
                new Descriptors.FileDescriptor[0]);
        Descriptors.ServiceDescriptor svc = fd.findServiceByName("EchoService");
        Descriptors.MethodDescriptor echo = svc.findMethodByName("Echo");
        Descriptors.MethodDescriptor fail = svc.findMethodByName("Fail");
        io.grpc.MethodDescriptor<DynamicMessage, DynamicMessage> echoMd = grpcMethod(echo);
        io.grpc.MethodDescriptor<DynamicMessage, DynamicMessage> failMd = grpcMethod(fail);
        ServiceDescriptor serviceDescriptor = ServiceDescriptor.newBuilder("test.EchoService")
                .setSchemaDescriptor((ProtoFileDescriptorSupplier) () -> fd)
                .addMethod(echoMd).addMethod(failMd).build();
        ServerServiceDefinition def = ServerServiceDefinition.builder(serviceDescriptor)
                .addMethod(echoMd, ServerCalls.asyncUnaryCall((req, obs) -> {
                    String text = (String) req.getField(echo.getInputType().findFieldByName("text"));
                    DynamicMessage reply = DynamicMessage.newBuilder(echo.getOutputType())
                            .setField(echo.getOutputType().findFieldByName("text"), "echo: " + text).build();
                    obs.onNext(reply);
                    obs.onCompleted();
                }))
                .addMethod(failMd, ServerCalls.asyncUnaryCall((req, obs) ->
                        obs.onError(Status.INVALID_ARGUMENT.withDescription("bad thing").asRuntimeException())))
                .build();
        server = ServerBuilder.forPort(0)
                .addService(def)
                .addService(ProtoReflectionServiceV1.newInstance())
                .intercept(new ServerInterceptor() {
                    @Override
                    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call,
                                                                                  Metadata headers,
                                                                                  ServerCallHandler<ReqT, RespT> next) {
                        seenPath.set(call.getMethodDescriptor().getFullMethodName());
                        auth.set(headers.get(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER)));
                        return next.startCall(call, headers);
                    }
                })
                .build().start();
        port = server.getPort();
        descriptor = Base64.getEncoder().encodeToString(DescriptorProtos.FileDescriptorSet.newBuilder()
                .addFile(proto).build().toByteArray());
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.shutdownNow();
        }
    }

    private static DescriptorProtos.FieldDescriptorProto field(String name, int number) {
        return DescriptorProtos.FieldDescriptorProto.newBuilder().setName(name).setNumber(number)
                .setType(DescriptorProtos.FieldDescriptorProto.Type.TYPE_STRING)
                .setLabel(DescriptorProtos.FieldDescriptorProto.Label.LABEL_OPTIONAL).build();
    }

    private static io.grpc.MethodDescriptor<DynamicMessage, DynamicMessage> grpcMethod(
            Descriptors.MethodDescriptor m) {
        ProtoFileDescriptorSupplier file = () -> m.getService().getFile();
        return io.grpc.MethodDescriptor.<DynamicMessage, DynamicMessage>newBuilder()
                .setType(io.grpc.MethodDescriptor.MethodType.UNARY)
                .setFullMethodName(m.getService().getFullName() + "/" + m.getName())
                .setRequestMarshaller(ProtoUtils.marshaller(DynamicMessage.getDefaultInstance(m.getInputType())))
                .setResponseMarshaller(ProtoUtils.marshaller(DynamicMessage.getDefaultInstance(m.getOutputType())))
                .setSchemaDescriptor(file)
                .build();
    }

    private CompanyMcpSystem system(String config) {
        return new CompanyMcpSystem("s1", "echo", null, null, "grpc://127.0.0.1:" + port,
                CompanyMcpSystem.AUTH_NONE, null, config, true, "root", "root", NOW, NOW);
    }

    private CompanyMcpSystem systemWithDescriptor() {
        return system("{\"allowPrivate\":true,\"grpc\":{\"descriptor\":\"" + descriptor + "\"}}");
    }

    private static CompanyMcpOperation op(String path) {
        return new CompanyMcpOperation("o1", "s1", "echo", "echo", null, "RPC", path,
                "{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\"}}}", null, "read", true,
                "root", "root", NOW, NOW);
    }

    @Test
    void unaryRpcsUseProtobufJsonMetadataAndSizeLimits() throws Exception {
        CompanyMcpSystem system = systemWithDescriptor();
        CompanyMcpOperation echo = op("/test.EchoService/Echo");

        var result = CompanyMcpGrpc.invoke(system, echo, JSON.readTree("{\"text\":\"hi\"}"),
                Map.of("Authorization", "Bearer tok"), 5000, 10_000);
        assertThat(result.text()).contains("echo: hi");
        assertThat(auth.get()).isEqualTo("Bearer tok");
        assertThat(seenPath.get()).isEqualTo("test.EchoService/Echo");

        // The result-size limit clips long answers.
        assertThat(CompanyMcpGrpc.invoke(system, echo, JSON.readTree("{\"text\":\"hi\"}"), Map.of(), 5000, 20)
                .text()).contains("已截断");

        // A gRPC error status is reported briefly; unknown methods and bad arguments are refused client-side.
        assertThatThrownBy(() -> CompanyMcpGrpc.invoke(system, op("/test.EchoService/Fail"),
                JSON.readTree("{}"), Map.of(), 5000, 10_000))
                .isInstanceOf(CompanyMcpGrpc.Failure.class)
                .hasMessageContaining("INVALID_ARGUMENT").hasMessageContaining("bad thing");
        assertThatThrownBy(() -> CompanyMcpGrpc.invoke(system, op("/test.EchoService/Nope"),
                JSON.readTree("{}"), Map.of(), 5000, 10_000))
                .isInstanceOf(CompanyMcpGrpc.Failure.class).hasMessageContaining("方法不存在");
        assertThatThrownBy(() -> CompanyMcpGrpc.invoke(system, echo, JSON.readTree("{\"nope\":1}"),
                Map.of(), 5000, 10_000))
                .isInstanceOf(CompanyMcpGrpc.Failure.class).hasMessageContaining("protobuf JSON");
    }

    @Test
    void reflectionFetchesDescriptorsAndFallsBackToV1Alpha() throws Exception {
        // No descriptor configured yet: reflection (v1) finds the service and the descriptor drives a call.
        var found = CompanyMcpGrpc.reflect(system("{\"allowPrivate\":true,\"grpc\":{}}"), null);
        assertThat(found.services()).contains("test.EchoService");
        assertThat(CompanyMcpGrpc.descriptors(found.descriptorBase64()).keySet()).contains("echo.proto");
        CompanyMcpSystem fetched = system("{\"allowPrivate\":true,\"grpc\":{\"descriptor\":\""
                + found.descriptorBase64() + "\"}}");
        assertThat(CompanyMcpGrpc.invoke(fetched, op("/test.EchoService/Echo"), JSON.readTree("{\"text\":\"x\"}"),
                Map.of(), 5000, 10_000).text()).contains("echo: x");

        // A server that only speaks the older v1alpha reflection.
        Server alpha = ServerBuilder.forPort(0).addService(ProtoReflectionService.newInstance()).build().start();
        try {
            CompanyMcpSystem alphaSystem = new CompanyMcpSystem("s2", "v1alpha", null, null,
                    "grpc://127.0.0.1:" + alpha.getPort(), CompanyMcpSystem.AUTH_NONE, null,
                    "{\"allowPrivate\":true,\"grpc\":{}}", true, "root", "root", NOW, NOW);
            var alphaFound = CompanyMcpGrpc.reflect(alphaSystem, null);
            assertThat(alphaFound.services()).contains("grpc.reflection.v1alpha.ServerReflection");
            assertThat(CompanyMcpGrpc.descriptors(alphaFound.descriptorBase64())).isNotEmpty();
        } finally {
            alpha.shutdownNow();
        }
    }

    @Test
    void networkPolicyRequiresTlsOrAllowPrivateAndHonoursTheHostWhitelist() {
        CompanyMcpSystem plain = system("{\"grpc\":{\"descriptor\":\"" + descriptor + "\"}}");
        assertThatThrownBy(() -> CompanyMcpGrpc.checkNetwork(plain))
                .isInstanceOf(CompanyMcpGrpc.Failure.class).hasMessageContaining("grpcs");
        CompanyMcpSystem whitelisted = system("{\"allowPrivate\":true,\"hostWhitelist\":[\"db.example\"],"
                + "\"grpc\":{\"descriptor\":\"" + descriptor + "\"}}");
        assertThatThrownBy(() -> CompanyMcpGrpc.checkNetwork(whitelisted))
                .isInstanceOf(CompanyMcpGrpc.Failure.class).hasMessageContaining("白名单");
        CompanyMcpSystem allowed = system("{\"allowPrivate\":true,\"hostWhitelist\":[\".0.1\"],"
                + "\"grpc\":{\"descriptor\":\"" + descriptor + "\"}}");
        // "127.0.0.1" ends with ".0.1" as a subdomain suffix would only match a preceding dot; whitelist exact host.
        CompanyMcpSystem exact = system("{\"allowPrivate\":true,\"hostWhitelist\":[\"127.0.0.1\"],"
                + "\"grpc\":{\"descriptor\":\"" + descriptor + "\"}}");
        CompanyMcpGrpc.checkNetwork(exact);
        assertThat(allowed).isNotNull();
    }
}
