package com.superagent.notify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.connector.ConnectorTransport;
import com.superagent.core.connector.McpServerSpec;
import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.Notification;
import com.superagent.core.notify.NotificationKind;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.notify.NotificationStatus;
import com.superagent.platform.connector.ConnectorService;
import com.superagent.runtime.mcp.McpClient;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The MCP channel calls the configured tool with the alert's fields, through the company's credential. */
class McpToolChannelTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void callsTheToolWithTheAlertAndFillsPlaceholders() throws Exception {
        ConnectorService connectors = mock(ConnectorService.class);
        McpClient mcp = mock(McpClient.class);
        McpServerSpec spec = new McpServerSpec("alerts", ConnectorTransport.HTTP, "https://example.com", Map.of(),
                null, List.of(), Map.of());
        when(connectors.specForRead("c1", null)).thenReturn(Optional.of(spec));
        when(mcp.callTool(eq(spec), eq("raise"), any(JsonNode.class), any(Duration.class)))
                .thenReturn(new McpClient.ToolCallResult(null, "ok"));

        McpToolChannel channel = new McpToolChannel(connectors, mcp);
        String config = JSON.writeValueAsString(Map.of("connector", "c1", "tool", "raise",
                "arguments", "{\"summary\":\"${title}\",\"body\":\"${body}\"}"));

        channel.send(channel(), notification(), config, "");

        ArgumentCaptor<JsonNode> args = ArgumentCaptor.forClass(JsonNode.class);
        verify(mcp).callTool(eq(spec), eq("raise"), args.capture(), any(Duration.class));
        assertThat(args.getValue().path("summary").asText()).isEqualTo("标题");
        assertThat(args.getValue().path("body").asText()).isEqualTo("正文");
    }

    private static ChannelInstance channel() {
        return new ChannelInstance("m1", ChannelType.MCP_TOOL, "alerts", null, true, null, NotificationSeverity.INFO,
                0, null, null, Instant.now());
    }

    private static Notification notification() {
        Instant now = Instant.now();
        return new Notification("n1", NotificationKind.ALERT, "test", NotificationSeverity.MAJOR, "标题", "正文",
                "https://example.com/a", Map.of(), "fp", NotificationStatus.FIRING, null, true, 1, now, now, null);
    }
}
