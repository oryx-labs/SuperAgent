package com.superagent.runtime.cli;

import com.superagent.core.chat.AgentRunRequest;

import java.util.List;

/** Qwen Code's ACP mode ({@code --acp}): the kept pool's view of it. */
final class QwenAcpProfile extends CliAcpProfile {

    QwenAcpProfile(QwenCliAgentRunner runner) {
        super(runner);
    }

    @Override
    public String label() {
        return "qwen";
    }

    @Override
    List<String> command(AgentRunRequest request) {
        List<String> cmd = new java.util.ArrayList<>(withModel(List.of(runner.command(), "--acp"), "-m", request));
        cmd.addAll(QwenCliAgentRunner.readOnlyTools(request)); // a kept read-only session is its own (the fingerprint)
        return cmd;
    }
}
