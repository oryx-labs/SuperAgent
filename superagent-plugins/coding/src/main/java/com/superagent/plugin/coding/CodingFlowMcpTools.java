package com.superagent.plugin.coding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.task.TaskNoteStore;
import com.superagent.runtime.mcp.McpGrants;
import com.superagent.runtime.mcp.McpToolException;
import com.superagent.runtime.mcp.McpToolProvider;
import com.superagent.runtime.mcp.McpToolResult;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static com.superagent.runtime.mcp.McpTools.opt;
import static com.superagent.runtime.mcp.McpTools.props;
import static com.superagent.runtime.mcp.McpTools.req;
import static com.superagent.runtime.mcp.McpTools.require;
import static com.superagent.runtime.mcp.McpTools.tool;

/**
 * Flow-adjusting tools for a coding task's agent: the user's message goes to the agent, and the agent changes the
 * flow of the harness through these (let the waiting step go on, skip a step, deliver now, change the verify
 * commands, ask the user). Each writes a note the harness reads after the turn and applies to the task's state.
 */
@Component
public class CodingFlowMcpTools implements McpToolProvider {

    static final String SKIP_NOTE = "编码·流程·跳过";
    static final String DELIVER_NOTE = "编码·流程·交付";
    static final String VERIFY_NOTE = "编码·流程·验证命令";
    static final String CONTINUE_NOTE = "编码·流程·继续";
    static final String WAIT_NOTE = "编码·流程·等待";
    static final List<String> TOOLS = List.of("mcp__superagent__coding_continue", "mcp__superagent__coding_skip_step",
            "mcp__superagent__coding_deliver", "mcp__superagent__coding_set_verify_commands",
            "mcp__superagent__coding_wait");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ObjectProvider<TaskNoteStore> store;

    public CodingFlowMcpTools(ObjectProvider<TaskNoteStore> store) {
        this.store = store;
    }

    @Override
    public Set<McpGrants.Kind> kinds() {
        return Set.of(McpGrants.Kind.TASK);
    }

    @Override
    public List<ObjectNode> tools() {
        return List.of(
                tool("coding_continue", "让当前正在等用户回复的步骤继续。不给 hint 时：规格=确认规格并开始开发；验证=再试一轮；"
                                + "审查=接受当前结果并进入交付；解决冲突=继续；交付=执行交付；开发=继续开发。"
                                + "给了 hint 时，把 hint 当作补充或修改意见交给这一步（规格=按它改规格；验证=按它修复；"
                                + "审查=按它返工；解决冲突=按它解决；开发=按它补做）。",
                        props(opt("hint", "string", "给这一步的补充或修改意见（可选）")), (String[]) null),
                tool("coding_skip_step", "跳过还没完成的验证（verify）或审查（review）步骤，直接往下走。",
                        props(req("step", "string", "要跳过的步骤：verify 或 review"), opt("reason", "string", "跳过的原因（可选）")),
                        "step"),
                tool("coding_deliver", "现在就交付：跳过还没做的验证和审查，把任务合并进目标分支（默认按任务当前的目标分支）。",
                        props(opt("target", "string", "要合并进的分支（可选）")), (String[]) null),
                tool("coding_set_verify_commands", "替换任务的验证命令（比如原来的命令在这台机器上跑不了）。",
                        props(req("commands", "array", "新的验证命令列表，每条一个 shell 命令")), "commands"),
                tool("coding_wait", "这一步先停下来等用户回复，question 会显示给用户。",
                        props(req("question", "string", "要问用户的问题")), "question"));
    }

    @Override
    public McpToolResult call(McpGrants.Grant grant, String name, JsonNode args) {
        TaskNoteStore notes = store.getIfAvailable();
        if (notes == null || grant.taskId() == null) {
            throw new McpToolException("只有编码任务能调整流程");
        }
        ObjectNode body = JSON.createObjectNode();
        body.put("at", Instant.now().toEpochMilli());
        String note;
        String done;
        switch (name) {
            case "coding_continue" -> {
                note = CONTINUE_NOTE;
                String hint = args.path("hint").asText("").strip();
                if (!hint.isEmpty()) {
                    body.put("hint", clip(hint, 4000));
                }
                done = "已记下：让当前步骤继续" + (hint.isEmpty() ? "" : "（按你的提示）");
            }
            case "coding_skip_step" -> {
                note = SKIP_NOTE;
                String step = require(args, "step").strip();
                if (!step.equals("verify") && !step.equals("review")) {
                    throw new McpToolException("只能跳过 verify 或 review，不能跳过 " + step);
                }
                body.put("step", step);
                String reason = args.path("reason").asText("").strip();
                if (!reason.isEmpty()) {
                    body.put("reason", clip(reason, 500));
                }
                done = "已记下：跳过 " + step;
            }
            case "coding_deliver" -> {
                note = DELIVER_NOTE;
                String target = args.path("target").asText("").strip();
                if (!target.isEmpty()) {
                    body.put("target", target);
                }
                done = "已记下：直接交付" + (target.isEmpty() ? "" : "到 " + target);
            }
            case "coding_set_verify_commands" -> {
                note = VERIFY_NOTE;
                ArrayNode cmds = body.putArray("commands");
                JsonNode given = args.path("commands");
                if (given.isArray()) {
                    given.forEach(c -> cmds.add(c.asText("").strip()));
                } else if (given.isTextual()) {
                    for (String line : given.asText().split("\\r?\\n")) {
                        if (!line.isBlank()) {
                            cmds.add(line.strip());
                        }
                    }
                }
                if (cmds.isEmpty()) {
                    throw new McpToolException("验证命令不能为空");
                }
                done = "已记下：验证命令换成 " + cmds.size() + " 条";
            }
            case "coding_wait" -> {
                note = WAIT_NOTE;
                body.put("question", clip(require(args, "question").strip(), 4000));
                done = "已记下：等用户回复";
            }
            default -> throw new McpToolException("Unknown tool: " + name);
        }
        try {
            notes.put(grant.taskId(), note, JSON.writeValueAsString(body));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new McpToolException("流程记录写入失败：" + e.getMessage());
        }
        return McpToolResult.ok(done + "。");
    }

    private static String clip(String v, int max) {
        return v.length() <= max ? v : v.substring(0, max);
    }
}
