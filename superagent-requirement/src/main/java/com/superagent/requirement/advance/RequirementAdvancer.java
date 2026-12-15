package com.superagent.requirement.advance;

import com.superagent.core.advancement.AdvanceCandidate;
import com.superagent.core.advancement.WaitKind;
import com.superagent.core.advancement.WorkItemAdvancer;
import com.superagent.core.advancement.WorkItemType;
import com.superagent.core.notice.Notice;
import com.superagent.core.notice.NoticeStore;
import com.superagent.core.requirement.NeedsYou;
import com.superagent.core.requirement.Requirement;
import com.superagent.core.requirement.RequirementStore;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * A requirement waiting on a person — approve a proposed one, confirm a finished one, or say how a stuck one goes on —
 * gets one nudge a day on that person's to-do page. Changing its status or scope stays with the person.
 */
@Component
public class RequirementAdvancer implements WorkItemAdvancer {

    private static final int LIMIT = 50;

    private final RequirementStore requirements;
    private final NoticeStore notices;

    public RequirementAdvancer(RequirementStore requirements, NoticeStore notices) {
        this.requirements = requirements;
        this.notices = notices;
    }

    @Override
    public WorkItemType type() {
        return WorkItemType.REQUIREMENT;
    }

    @Override
    public List<AdvanceCandidate> waiting() {
        String day = String.valueOf(Instant.now().getEpochSecond() / 86_400);
        return requirements.needingYou(LIMIT).stream()
                .filter(r -> r.owner() != null && !r.owner().isBlank() && r.needsYou() != null)
                .map(r -> {
                    String scope = r.projectId() == null ? "" : r.projectId();
                    return new AdvanceCandidate(type(), scope + "|" + r.key(), r.owner(), r.projectId(),
                            r.label() + " " + r.title(),
                            r.needsYou() == NeedsYou.STUCK ? WaitKind.BLOCKED : WaitKind.APPROVAL,
                            "requirement:" + scope + "|" + r.key() + ":" + day, why(r));
                })
                .toList();
    }

    private static String why(Requirement r) {
        String what = switch (r.needsYou()) {
            case APPROVE -> "等你批准";
            case CONFIRM_DONE -> "等你确认是否做完";
            case STUCK -> "任务反复失败，等你决定怎么继续";
        };
        return "需求 " + r.label() + "「" + r.title() + "」" + what
                + (r.needsNote() == null || r.needsNote().isBlank() ? "" : "：" + r.needsNote());
    }

    @Override
    public boolean remind(AdvanceCandidate item, String reason) {
        String[] parts = item.refId().split("\\|", 2);
        String scope = parts.length > 1 ? parts[0] : "";
        String key = "requirement:" + scope + ":" + (parts.length > 1 ? parts[1] : parts[0]);
        String title = item.title() == null || item.title().isBlank() ? "需求在等你" : item.title();
        Notice existing = notices.findByKey(item.owner(), key).orElse(null);
        if (existing != null) {
            notices.save(existing.with(Notice.Kind.CONFIRM, Notice.State.OPEN, title, reason, existing.actor()));
        } else {
            Instant now = Instant.now();
            notices.save(new Notice(java.util.UUID.randomUUID().toString(), item.owner(), key, Notice.Kind.CONFIRM,
                    Notice.State.OPEN, title, reason, "SuperAgent", "requirement", item.refId(), now, now));
        }
        return true;
    }
}
