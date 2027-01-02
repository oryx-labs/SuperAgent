package com.superagent.agent.chat;

import com.superagent.core.project.ProjectAccess;
import com.superagent.core.project.ProjectRepo;
import com.superagent.worker.hub.WorkspacePlacement;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What a project's agent may write in a chat besides its own workspace: its project's repositories where the speaker
 * keeps them on their computer (their "my path" on the project's repository), and only inside the directories they
 * allow there. The allowed directories are the person's outer bound for every agent of theirs; one project's agent
 * never gets another project's checkout just because both sit inside that bound.
 */
final class ChatWriteDirs {

    static final String NO_BOUND = "这台执行机器没有设置允许 Agent 修改的目录（本机：superagent.worker.local.roots；个人电脑：SUPERAGENT_ALLOWED_DIRS）。";

    private ChatWriteDirs() {
    }

    /** {@code bound}: the directories the machine allows (see {@link WorkspacePlacement#chatWriteDirs}). */
    static ChatService.ChatRepositoryAccess forProject(ProjectAccess projects, String projectId, String agentId,
                                                      List<String> bound, String user) {
        List<ProjectRepo> repos = projects.reposOfAgent(agentId);
        if (repos.isEmpty()) {
            return new ChatService.ChatRepositoryAccess(List.of(),
                    "项目还没有登记仓库：这个项目的 Agent 只能改它自己的工作目录。要改代码，请在项目页添加仓库，并填写仓库在你电脑上的路径。");
        }
        List<String> paths = repos.stream()
                .map(r -> r.remote() ? projects.localRepoPath(projectId, r.location(), user).orElse(null) : r.location())
                .filter(Objects::nonNull).map(String::strip).filter(p -> !p.isEmpty()).distinct().toList();
        if (paths.isEmpty()) {
            return new ChatService.ChatRepositoryAccess(List.of(),
                    "你还没在项目页填写本项目仓库在你电脑上的路径（仓库行的「我电脑上的路径」）：填好后 Agent 才能直接修改它。");
        }
        if (bound.isEmpty()) {
            return new ChatService.ChatRepositoryAccess(List.of(), NO_BOUND);
        }
        List<String> allowed = new ArrayList<>();
        List<String> outside = new ArrayList<>();
        for (String p : paths) {
            (bound.stream().anyMatch(d -> WorkspacePlacement.within(p, d)) ? allowed : outside).add(p);
        }
        List<String> why = new ArrayList<>();
        if (paths.size() < repos.size()) {
            why.add("部分仓库你还没在项目页填写在你电脑上的路径。");
        }
        if (!outside.isEmpty()) {
            why.add("这些路径不在你电脑允许 Agent 使用的目录里：" + String.join("、", outside)
                    + "。在那台电脑的允许目录里加上它们后就能修改。");
        }
        return new ChatService.ChatRepositoryAccess(List.copyOf(allowed), why.isEmpty() ? null : String.join(" ", why));
    }
}
