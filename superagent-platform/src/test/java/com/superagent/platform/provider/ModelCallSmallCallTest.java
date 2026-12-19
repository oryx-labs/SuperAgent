package com.superagent.platform.provider;

import com.superagent.core.chat.AgentRunner;
import com.superagent.core.chat.AgentType;
import com.superagent.core.chat.RunCredential;
import com.superagent.core.gateway.ModelRunLease;
import com.superagent.core.gateway.ModelRunLeaseService;
import com.superagent.core.usage.UsageContext;
import com.superagent.core.usage.UsageRecorder;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A small call (ModelCall) goes through the model gateway with a run token when the company has it on for the CLI. */
class ModelCallSmallCallTest {

    private HttpServer gateway;
    private final List<String> seen = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws IOException {
        gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/model/", x -> {
            seen.add(x.getRequestURI().getRawPath() + " auth=" + x.getRequestHeaders().getFirst("Authorization")
                    + " xkey=" + x.getRequestHeaders().getFirst("x-api-key") + " body="
                    + new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            boolean openai = x.getRequestURI().getPath().startsWith("/model/openai/");
            String json = openai
                    ? "{\"choices\":[{\"message\":{\"content\":\"yes\"}}],"
                    + "\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":3,"
                    + "\"prompt_tokens_details\":{\"cached_tokens\":4}}}"
                    : "{\"content\":[{\"type\":\"text\",\"text\":\"yes\"}],"
                    + "\"usage\":{\"input_tokens\":12,\"cache_read_input_tokens\":30,\"output_tokens\":5}}";
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().set("Content-Type", "application/json");
            x.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = x.getResponseBody()) {
                out.write(bytes);
            }
        });
        gateway.start();
    }

    @AfterEach
    void stop() {
        gateway.stop(0);
    }

    @Test
    void theSmallCallUsesARunTokenOnTheGatewaysAnthropicEntryAndBooksWithTheRunId() {
        AgentRunner runner = mock(AgentRunner.class);
        when(runner.type()).thenReturn(AgentType.CLAUDE);
        ProviderService providers = mock(ProviderService.class);
        when(providers.cliFor("claude-sonnet-4")).thenReturn(Optional.of("claude"));
        CredentialService credentials = mock(CredentialService.class);
        when(credentials.current("claude", "claude-sonnet-4")).thenReturn(new CredentialService.Choice(
                new RunCredential("k1", null, "sk-company", false)));
        ModelRunLeaseService leases = mock(ModelRunLeaseService.class);
        when(leases.issueLocal(eq("task-1"), any(), eq("alice"), eq("claude"), eq("claude-sonnet-4"), any(), any()))
                .thenReturn(new ModelRunLease("tok-small", "http://127.0.0.1:" + gateway.getAddress().getPort()
                        + "/model/anthropic", "run-small", "task-1", "claude", "claude-sonnet-4"));
        UsageRecorder recorder = mock(UsageRecorder.class);
        ModelCall call = new ModelCall(List.of(runner), providers, credentials);
        call.setModelRunLeases(leases);
        call.setUsageRecorder(recorder);

        String answer = call.ask("claude-sonnet-4", "is this hard?", 30, new UsageContext("alice",
                UsageContext.SOURCE_MODEL_CHOICE, "agent-1", "task-1", "sess-1", "claude", "msg-1", "step-1"));

        assertThat(answer).isEqualTo("yes");
        assertThat(seen).singleElement().satisfies(s -> assertThat(s)
                .contains("/model/anthropic/v1/messages", "xkey=tok-small", "is this hard?")
                .doesNotContain("sk-company"));
        ArgumentCaptor<UsageContext> ctx = ArgumentCaptor.forClass(UsageContext.class);
        ArgumentCaptor<String> tokens = ArgumentCaptor.forClass(String.class);
        verify(recorder).record(ctx.capture(), tokens.capture());
        assertThat(ctx.getValue()).extracting(UsageContext::source, UsageContext::user, UsageContext::agentId,
                        UsageContext::taskId, UsageContext::sessionId, UsageContext::messageId, UsageContext::step,
                        UsageContext::runId)
                .containsExactly(UsageContext.SOURCE_MODEL_CHOICE, "alice", "agent-1", "task-1", "sess-1", "msg-1",
                        "step-1", "run-small");
        assertThat(tokens.getValue()).contains("\"input\":12", "\"cacheRead\":30", "\"output\":5");
        verify(leases).revoke("tok-small");
    }

    @Test
    void anOpenAiProtocolSmallCallTakesTheGatewaysChatEntry() {
        AgentRunner runner = mock(AgentRunner.class);
        when(runner.type()).thenReturn(AgentType.KIMI);
        ProviderService providers = mock(ProviderService.class);
        when(providers.cliFor("kimi-k2")).thenReturn(Optional.of("kimi"));
        CredentialService credentials = mock(CredentialService.class);
        when(credentials.current("kimi", "kimi-k2")).thenReturn(new CredentialService.Choice(
                new RunCredential("k2", null, "sk-company", false)));
        ModelRunLeaseService leases = mock(ModelRunLeaseService.class);
        when(leases.issueLocal(any(), any(), any(), eq("kimi"), eq("kimi-k2"), any(), any()))
                .thenReturn(new ModelRunLease("tok-kimi", "http://127.0.0.1:" + gateway.getAddress().getPort()
                        + "/model/openai", "run-k", "turn-k", "kimi", "kimi-k2"));
        UsageRecorder recorder = mock(UsageRecorder.class);
        ModelCall call = new ModelCall(List.of(runner), providers, credentials);
        call.setModelRunLeases(leases);
        call.setUsageRecorder(recorder);

        String answer = call.ask("kimi-k2", "summarize", 30,
                new UsageContext("alice", UsageContext.SOURCE_MEMORY, null, null, "sess-2", "kimi"));

        assertThat(answer).isEqualTo("yes");
        assertThat(seen).singleElement().satisfies(s -> assertThat(s)
                .contains("/model/openai/chat/completions", "auth=Bearer tok-kimi"));
        verify(runner, never()).run(any(), any(), any());
    }

    @Test
    void withoutTheGatewayTheSmallCallStillGoesDirectOnTheCompanysKey() throws Exception {
        HttpServer vendor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        List<String> atVendor = new CopyOnWriteArrayList<>();
        vendor.createContext("/v1/messages", x -> {
            atVendor.add("key=" + x.getRequestHeaders().getFirst("x-api-key"));
            byte[] bytes = "{\"content\":[{\"type\":\"text\",\"text\":\"direct\"}],"
                    .concat("\"usage\":{\"input_tokens\":1,\"output_tokens\":1}}").getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().set("Content-Type", "application/json");
            x.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = x.getResponseBody()) {
                out.write(bytes);
            }
        });
        vendor.start();
        try {
            AgentRunner runner = mock(AgentRunner.class);
            when(runner.type()).thenReturn(AgentType.CLAUDE);
            ProviderService providers = mock(ProviderService.class);
            when(providers.cliFor("claude-sonnet-4")).thenReturn(Optional.of("claude"));
            CredentialService credentials = mock(CredentialService.class);
            when(credentials.current("claude", "claude-sonnet-4")).thenReturn(new CredentialService.Choice(
                    new RunCredential("k1", "http://127.0.0.1:" + vendor.getAddress().getPort(), "sk-company", false)));
            ModelRunLeaseService leases = mock(ModelRunLeaseService.class); // issueLocal → null (default)
            ModelCall call = new ModelCall(List.of(runner), providers, credentials);
            call.setModelRunLeases(leases);

            String answer = call.ask("claude-sonnet-4", "hi", 30,
                    new UsageContext("alice", UsageContext.SOURCE_MEMORY, null, null, "s1", "claude"));

            assertThat(answer).isEqualTo("direct");
            assertThat(atVendor).singleElement().isEqualTo("key=sk-company");
            assertThat(seen).isEmpty();
            verify(leases, never()).revoke(any());
        } finally {
            vendor.stop(0);
        }
    }
}
