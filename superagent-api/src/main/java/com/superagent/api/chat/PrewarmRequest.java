package com.superagent.api.chat;

/**
 * The sender has started typing to an agent: start the CLI their message will run on. {@code model} and
 * {@code effort} are what the message will be sent with (null: the conversation's defaults).
 */
public record PrewarmRequest(String model, String effort) {

    public PrewarmRequest {
        model = model == null || model.isBlank() ? null : model.strip();
        effort = effort == null || effort.isBlank() ? null : effort.strip();
    }
}
