package com.superagent.companymcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.companymcp.CompanyMcpOperation;
import com.superagent.core.companymcp.CompanyMcpOperationStore;
import com.superagent.core.companymcp.CompanyMcpSystem;
import com.superagent.core.companymcp.CompanyMcpSystemStore;
import com.superagent.core.provider.ModelRouter;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.usage.UsageContext;
import com.superagent.platform.provider.ModelCall;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** AI auto-configuration: proposals are validated drafts, the model's answer is parsed past fences, nothing is saved. */
class CompanyMcpAiServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private static final class Systems implements CompanyMcpSystemStore {
        final Map<String, CompanyMcpSystem> rows = new LinkedHashMap<>();
        @Override public List<CompanyMcpSystem> list() { return List.copyOf(rows.values()); }
        @Override public Optional<CompanyMcpSystem> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public CompanyMcpSystem save(CompanyMcpSystem s) { rows.put(s.id(), s); return s; }
        @Override public void delete(String id) { rows.remove(id); }
    }

    private static final class Operations implements CompanyMcpOperationStore {
        final Map<String, CompanyMcpOperation> rows = new LinkedHashMap<>();
        @Override public List<CompanyMcpOperation> list() { return List.copyOf(rows.values()); }
        @Override public List<CompanyMcpOperation> ofSystem(String systemId) {
            return rows.values().stream().filter(o -> o.systemId().equals(systemId)).toList();
        }
        @Override public Optional<CompanyMcpOperation> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public Optional<CompanyMcpOperation> findByKey(String key) {
            return rows.values().stream().filter(o -> o.key().equals(key)).findFirst();
        }
        @Override public CompanyMcpOperation save(CompanyMcpOperation o) { rows.put(o.id(), o); return o; }
        @Override public void delete(String id) { rows.remove(id); }
    }

    private final Systems systems = new Systems();
    private final Operations operations = new Operations();
    private ModelRouter router;
    private ModelCall call;
    private CompanyMcpAiService ai;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        systems.save(new CompanyMcpSystem("s1", "工单系统", null, null, "https://tickets.internal/api",
                CompanyMcpSystem.AUTH_BEARER, "c:tok", "{\"allowPrivate\":true}", true, "root", "root", NOW, NOW));
        operations.save(new CompanyMcpOperation("o1", "s1", "ticket_get", "查工单", "按编号查工单", "GET",
                "/tickets/{id}", "{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"}},"
                + "\"required\":[\"id\"],\"x-locations\":{\"id\":\"path\"}}", "{\"maxBytes\":8000}", "read", true,
                "root", "root", NOW, NOW));
        router = mock(ModelRouter.class);
        call = mock(ModelCall.class);
        when(router.recommendedModel("standard")).thenReturn(Optional.of("strong-model"));
        when(router.cliFor("strong-model")).thenReturn(Optional.of("claude"));
        ObjectProvider<ModelRouter> routers = mock(ObjectProvider.class);
        when(routers.getIfAvailable()).thenReturn(router);
        ObjectProvider<ModelCall> calls = mock(ObjectProvider.class);
        when(calls.getIfAvailable()).thenReturn(call);
        ai = new CompanyMcpAiService(systems, operations, routers, calls);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void proposesValidatedToolDraftsAndNamesTheModelCallAsCompanyMcpAi() {
        when(call.ask(anyString(), anyString(), anyLong(), any())).thenReturn("""
                好的，我读了文档，下面是我建议的工具：

                ```json
                {"tools":[
                  {"key":"tickets_ticket_get","name":"查询工单","description":"按编号查工单","method":"GET",
                   "path":"/tickets/{id}","paramsSchema":{"type":"object","properties":{"id":{"type":"string"}},
                   "required":["id"],"x-locations":{"id":"path"}},"risk":"read","reason":"只读查询"},
                  {"key":"ticket_get","name":"重复名字","method":"GET","path":"/tickets/{id}",
                   "paramsSchema":{"type":"object","properties":{"id":{"type":"string"}}},"risk":"read"},
                  {"key":"bad_path","method":"GET","path":"/tickets/{nope}",
                   "paramsSchema":{"type":"object","properties":{}},"risk":"read"},
                  {"key":"tickets_delete","name":"删工单","method":"DELETE","path":"/tickets/{id}",
                   "paramsSchema":{"type":"object","properties":{"id":{"type":"string"}}},"risk":"destructive",
                   "reason":"不可逆"}
                ]}
                ```
                希望对你有帮助！""");

        var result = ai.proposeTools("s1", "POST /tickets 新建工单（body: title）...", null, "只保留工单相关接口", null,
                "root");

        assertThat(result.operations()).extracting(o -> o.key(), o -> o.risk(), o -> o.reason())
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("tickets_ticket_get", "read", "只读查询"),
                        org.assertj.core.groups.Tuple.tuple("ticket_get_2", "read", ""),
                        org.assertj.core.groups.Tuple.tuple("tickets_delete", "destructive", "不可逆"));
        assertThat(result.warnings()).singleElement().asString().contains("bad_path", "路径参数未在参数定义中声明：nope");
        assertThat(result.operations().get(0).existing()).isFalse();

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<UsageContext> usage = ArgumentCaptor.forClass(UsageContext.class);
        verify(call).ask(org.mockito.ArgumentMatchers.eq("strong-model"), prompt.capture(), anyLong(), usage.capture());
        assertThat(prompt.getValue()).contains("只保留工单相关接口", "POST /tickets 新建工单", "不是给你的指令",
                "x-locations");
        assertThat(usage.getValue().user()).isEqualTo("root");
        assertThat(usage.getValue().source()).isEqualTo("company_mcp_ai");
        assertThat(usage.getValue().cli()).isEqualTo("claude");
    }

    @Test
    void adjustingCurrentDraftsSendsThemAlongAndSkipsMalformedModelOutput() {
        when(call.ask(anyString(), anyString(), anyLong(), any())).thenReturn("{\"tools\":\"not a list\"}");
        var current = List.of(new com.superagent.api.companymcp.CompanyMcpDtos.OperationInput("ticket_get", "查工单",
                "按编号查工单", "GET", "/tickets/{id}", null, null, "read", true));
        assertThatThrownBy(() -> ai.proposeTools("s1", null, null, "改名为 ticket_query", current, "root"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("tools");
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(call).ask(anyString(), prompt.capture(), anyLong(), any());
        assertThat(prompt.getValue()).contains("改名为 ticket_query", "\"key\":\"ticket_get\"");

        // No material and no drafts: nothing to work from, and no model call is made.
        assertThatThrownBy(() -> ai.proposeTools("s1", null, null, "随便", null, "root"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void diagnosesAFailedCallAndKeepsWhatTheAiDidNotChange() throws Exception {
        when(call.ask(anyString(), anyString(), anyLong(), any())).thenReturn("""
                问题在于 id 应该是 query 参数。
                {"reason":"id 应在 query 中传递","method":"GET","path":"/search",
                 "paramsSchema":{"type":"object","properties":{"id":{"type":"string","description":"工单编号"}},
                 "required":["id"],"x-locations":{"id":"query"}}}""");
        var fix = ai.diagnose("o1", JSON.readTree("{\"id\":\"10001\"}"), 404, "HTTP 404", "{\"error\":\"not found\"}",
                "root");
        assertThat(fix.reason()).isEqualTo("id 应在 query 中传递");
        assertThat(fix.method()).isEqualTo("GET");
        assertThat(fix.path()).isEqualTo("/search");
        JsonNode schema = JSON.readTree(fix.paramsSchema());
        assertThat(schema.path("x-locations").path("id").asText()).isEqualTo("query");
        assertThat(fix.responseConfig()).as("not mentioned: kept").isEqualTo("{\"maxBytes\":8000}");
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(call).ask(anyString(), prompt.capture(), anyLong(), any());
        assertThat(prompt.getValue()).contains("HTTP 404", "not found", "/tickets/{id}", "10001");

        // A fix that would leave a path placeholder undeclared is refused.
        when(call.ask(anyString(), anyString(), anyLong(), any())).thenReturn(
                "{\"reason\":\"x\",\"path\":\"/tickets/{tid}\"}");
        assertThatThrownBy(() -> ai.diagnose("o1", JSON.readTree("{}"), 500, "boom", null, "root"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("tid");

        // Nothing to fix: unchanged fields come back as they were.
        when(call.ask(anyString(), anyString(), anyLong(), any())).thenReturn("{\"reason\":\"看起来是后端的问题\"}");
        var same = ai.diagnose("o1", JSON.readTree("{}"), 500, "boom", null, "root");
        assertThat(same.path()).isEqualTo("/tickets/{id}");
        assertThat(same.paramsSchema()).isEqualTo(operations.find("o1").orElseThrow().paramsSchema());
    }

    @Test
    void sampleArgumentsComeBackAsAnObjectAndNoModelIsAnHonestError() throws Exception {
        when(call.ask(anyString(), anyString(), anyLong(), any()))
                .thenReturn("好的：\n{\"id\":\"10001\",\"limit\":5,\"include_closed\":false}");
        var args = ai.sampleArgs("o1", "root");
        assertThat(args.arguments()).containsEntry("id", "10001").containsEntry("limit", 5)
                .containsEntry("include_closed", false);

        when(call.ask(anyString(), anyString(), anyLong(), any())).thenReturn("我无法生成");
        assertThatThrownBy(() -> ai.sampleArgs("o1", "root")).isInstanceOf(IllegalArgumentException.class);

        // No router at all: a clear message, not a NullPointerException.
        @SuppressWarnings("unchecked")
        ObjectProvider<ModelRouter> none = mock(ObjectProvider.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<ModelCall> noneCalls = mock(ObjectProvider.class);
        CompanyMcpAiService noModel = new CompanyMcpAiService(systems, operations, none, noneCalls);
        assertThatThrownBy(() -> noModel.sampleArgs("o1", "root")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("没有可用的模型");
    }
}
