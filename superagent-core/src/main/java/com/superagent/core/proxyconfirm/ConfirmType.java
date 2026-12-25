package com.superagent.core.proxyconfirm;

/** What SuperAgent may confirm on a user's behalf, by tier (1 = default on, 2 = opt-in with a trace, 3 = never). */
public enum ConfirmType {
    TASK_PARAMS(1, false),
    CODING_SPEC(1, false),
    WRITING_OUTLINE(1, false),
    /** A running task asked something, or waits on a plan: answered from its materials (advancement). */
    TASK_ANSWER(1, false),
    /** A task's check or review ran out of rounds: one more round, on a stronger model (advancement). */
    TASK_RETRY(1, false),
    MERGE_LOCAL(2, false),
    CONTINUATION(2, true),
    SUBTASK_SPLIT(2, true),
    OPEN_PR(3, false),
    COLLABORATOR(3, false),
    DELETE(3, false),
    OVER_BUDGET(3, false),
    CREDENTIALS(3, false),
    /** A write call to one of the company's own MCP systems, from a task or a background run (tier 2: opt-in). */
    COMPANY_MCP_WRITE(2, false),
    /** A destructive call to one of the company's own MCP systems: never confirmed for anyone but the person. */
    COMPANY_MCP_DESTRUCTIVE(3, false);

    private final int tier;
    private final boolean revocable;

    ConfirmType(int tier, boolean revocable) {
        this.tier = tier;
        this.revocable = revocable;
    }

    public int tier() {
        return tier;
    }

    /** Whether a confirmation of this type can be taken back while its task has not started. */
    public boolean revocable() {
        return revocable;
    }

    public boolean allowed() {
        return tier < 3;
    }

    /** What the user sees in a to-do item or chat notice: plain words, never the enum name. */
    public String label() {
        return switch (this) {
            case TASK_PARAMS -> "任务参数";
            case CODING_SPEC -> "编码规格";
            case WRITING_OUTLINE -> "写作提纲";
            case TASK_ANSWER -> "任务里的问题";
            case TASK_RETRY -> "换模型重试";
            case MERGE_LOCAL -> "合并到本地";
            case CONTINUATION -> "接着做";
            case SUBTASK_SPLIT -> "拆成子任务";
            case OPEN_PR -> "开 PR";
            case COLLABORATOR -> "邀请或移除协作者";
            case DELETE -> "删除";
            case OVER_BUDGET -> "超出预算";
            case CREDENTIALS -> "密钥和授权";
            case COMPANY_MCP_WRITE -> "写入公司 MCP 系统";
            case COMPANY_MCP_DESTRUCTIVE -> "公司 MCP 系统的删除操作";
        };
    }
}
