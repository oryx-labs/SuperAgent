package com.superagent.orchestrator.advance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.provider.ModelRouter;
import com.superagent.core.requirement.Requirement;
import com.superagent.core.usage.UsageContext;
import com.superagent.platform.provider.ModelCall;
import com.superagent.platform.settings.SettingsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The project SuperAgent's scope review of a stuck requirement: the company's model reads the requirement and why
 * its tasks failed and either drafts a new scope (title / description) or says the failure isn't about scope.
 * Billing goes to the requirement's owner under the requirement source. Any model or parse failure is thrown: the
 * caller retries on a later pass rather than recording a wrong "nothing to change".
 */
@Component
public class ScopeChangePlanner {

    private static final ObjectMapper JSON = new ObjectMapper();
    static final long DRAFT_SECONDS = 60;

    private final ModelCall call;
    private final SettingsService settings;
    private ModelRouter router; // null in tests: the configured default model

    public ScopeChangePlanner(ModelCall call, SettingsService settings) {
        this.call = call;
        this.settings = settings;
    }

    @Autowired(required = false)
    void setRouter(ModelRouter router) {
        this.router = router;
    }

    /** {@code change}: whether the scope should change; then the new title / description and why. */
    public record Draft(boolean change, String title, String description, String reason) {
    }

    public Draft draft(Requirement r, List<String> failures) {
        String answer = call.ask(model(), prompt(r, failures), DRAFT_SECONDS,
                new UsageContext(r.owner(), UsageContext.SOURCE_REQUIREMENT, null, null, null, null));
        return parse(answer, r.title());
    }

    private String model() {
        List<String> models = router == null ? List.of() : router.chatModels();
        if (!models.isEmpty()) {
            return models.get(0);
        }
        return settings == null ? null : settings.agentDefaultModel();
    }

    static String prompt(Requirement r, List<String> failures) {
        StringBuilder sb = new StringBuilder("你是项目的主 Agent。下面这条需求关联的任务失败了，需要判断是不是需求范围本身的问题"
                + "（太大、不切实际、说明和限制矛盾、漏了重要约束），要不要改需求范围。\n\n");
        sb.append("需求：").append(r.title() == null ? "" : r.title().strip()).append('\n');
        sb.append("说明：\n").append(r.description() == null || r.description().isBlank() ? "（无）" : r.description().strip())
                .append("\n\n");
        sb.append("失败的任务：\n");
        if (failures == null || failures.isEmpty()) {
            sb.append("- （没有失败任务的细节）\n");
        } else {
            failures.forEach(f -> sb.append("- ").append(f).append('\n'));
        }
        sb.append("\n只有确属范围问题才改；如果是权限、环境、临时网络之类，或者重试就可能做成，就不要改（change 填 false）。\n")
                .append("要改时写出完整的新说明（保留原本要做成的目标，不要借机扩大范围），标题必要时也可以改；")
                .append("reason 用一两句话说明为什么改。\n\n")
                .append("只输出一个 JSON：{\"change\": true 或 false, \"title\": \"新标题（不用改可省略）\", ")
                .append("\"description\": \"新的完整说明（不用改可省略）\", \"reason\": \"理由\"}");
        return sb.toString();
    }

    static Draft parse(String answer, String oldTitle) {
        if (answer == null || answer.isBlank()) {
            throw new IllegalStateException("模型没有回答");
        }
        int start = answer.indexOf('{');
        int end = answer.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalStateException("模型没有按格式回答");
        }
        JsonNode node;
        try {
            node = JSON.readTree(answer.substring(start, end + 1));
        } catch (Exception e) {
            throw new IllegalStateException("模型没有按格式回答", e);
        }
        boolean change = node.path("change").asBoolean(false);
        String reason = node.path("reason").asText("").strip();
        if (!change) {
            return new Draft(false, null, null, cut(reason, 500));
        }
        String description = node.path("description").asText("").strip();
        if (description.isEmpty()) {
            throw new IllegalStateException("模型说改范围但没有给出新的说明");
        }
        String title = node.path("title").asText("").strip();
        if (title.isEmpty()) {
            title = oldTitle == null ? "" : oldTitle;
        }
        return new Draft(true, cut(title, 500), cut(description, 16000), cut(reason, 500));
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
