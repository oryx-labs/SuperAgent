package com.superagent.orchestrator.advance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.provider.ModelRouter;
import com.superagent.core.requirement.Requirement;
import com.superagent.core.usage.UsageContext;
import com.superagent.platform.provider.ModelCall;
import com.superagent.platform.settings.SettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * The project SuperAgent's split plan for a requirement: the company's model is asked for one to three tasks and
 * which of them wait for which earlier ones. A simple requirement comes back as one task; an empty plan (no model,
 * no answer, a malformed one) leaves the caller to make a single task from the requirement itself. Billing goes to
 * the project owner under the SuperAgent source.
 */
@Component
public class TaskSplitPlanner {

    private static final Logger log = LoggerFactory.getLogger(TaskSplitPlanner.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    /** A requirement is split into at most this many tasks: enough for design / build / verify without a fan-out. */
    static final int MAX_TASKS = 3;
    static final long PLAN_SECONDS = 60;
    private static final int MAX_TITLE = 200;
    private static final int MAX_BRIEF = 6000;

    private final ModelCall call;
    private final SettingsService settings;
    private ModelRouter router; // null in tests: the configured default model

    public TaskSplitPlanner(ModelCall call, SettingsService settings) {
        this.call = call;
        this.settings = settings;
    }

    @Autowired(required = false)
    void setRouter(ModelRouter router) {
        this.router = router;
    }

    /** One task of a plan; {@code dependsOn} are 0-based indices of earlier tasks in the same plan. */
    public record PlannedTask(String title, String brief, List<Integer> dependsOn) {
        public PlannedTask {
            dependsOn = dependsOn == null ? List.of() : List.copyOf(dependsOn);
        }
    }

    /** The plan, one to {@link #MAX_TASKS} tasks; empty when nothing usable came back. */
    public List<PlannedTask> plan(Requirement r) {
        try {
            String answer = call.ask(model(), prompt(r), PLAN_SECONDS,
                    new UsageContext(r.owner(), UsageContext.SOURCE_SUPERAGENT, null, null, null, null));
            return parse(answer);
        } catch (RuntimeException e) {
            log.warn("planning the split of requirement {} failed, one task is made instead: {}", r.label(),
                    e.getMessage());
            return List.of();
        }
    }

    private String model() {
        List<String> models = router == null ? List.of() : router.chatModels();
        if (!models.isEmpty()) {
            return models.get(0);
        }
        return settings == null ? null : settings.agentDefaultModel();
    }

    static String prompt(Requirement r) {
        String description = r.description() == null || r.description().isBlank() ? "（无，按标题判断）"
                : r.description().strip();
        return """
                你是项目的主 Agent，正在把一条已批准的需求拆成可独立执行的任务，并排好先后依赖。

                需求：%s
                说明：
                %s

                要求：
                1. 拆成 1–3 个任务。需求本身简单、一个任务就能做完时只给 1 个任务，不要为了拆而拆。
                2. 每个任务写清 title（一句话）和 brief（目标、范围、验收标准；需求说明里已有的约束不要丢）。
                3. 有先后依赖时，在 depends_on 里写它依赖的前面任务的编号（从 0 开始，只能引用排在它前面的任务）；可以并行的不写。不要出现循环依赖。
                4. 只做这条需求里的事，不创建子 Agent，不写无关任务。

                只输出一个 JSON 数组，例如：
                [{"title":"…","brief":"…","depends_on":[]},{"title":"…","brief":"…","depends_on":[0]}]
                """.formatted(r.title() == null ? "" : r.title().strip(), description);
    }

    /** The tasks in the answer's JSON array; dependencies on later or unknown tasks are dropped. */
    static List<PlannedTask> parse(String answer) {
        if (answer == null) {
            return List.of();
        }
        int start = answer.indexOf('[');
        int end = answer.lastIndexOf(']');
        if (start < 0 || end <= start) {
            return List.of();
        }
        try {
            JsonNode root = JSON.readTree(answer.substring(start, end + 1));
            if (!root.isArray()) {
                return List.of();
            }
            List<PlannedTask> out = new ArrayList<>();
            for (JsonNode node : root) {
                if (out.size() >= MAX_TASKS) {
                    break;
                }
                String title = node.path("title").asText("").strip();
                if (title.isEmpty()) {
                    continue;
                }
                String brief = node.path("brief").asText("").strip();
                if (brief.isEmpty()) {
                    brief = title;
                }
                int index = out.size();
                List<Integer> dependsOn = new ArrayList<>();
                JsonNode deps = node.path("depends_on");
                if (deps.isArray()) {
                    for (JsonNode d : deps) {
                        if (d.canConvertToInt()) {
                            int i = d.asInt();
                            if (i >= 0 && i < index && !dependsOn.contains(i)) {
                                dependsOn.add(i);
                            }
                        }
                    }
                }
                out.add(new PlannedTask(cut(title, MAX_TITLE), cut(brief, MAX_BRIEF), dependsOn));
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
