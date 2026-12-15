package com.superagent.core.notify;

/** The kind of delivery target a channel instance is. */
public enum ChannelType {
    /** The to-do page, through NoticeService. */
    INAPP,
    /** A group robot: Feishu, DingTalk or WeCom incoming webhook. */
    IM_BOT,
    /** A generic HTTP endpoint, configured with headers and an optional HMAC. */
    WEBHOOK,
    /** Text messages through the company's SMS account. */
    SMS,
    /** Mail through the company's SMTP server. */
    EMAIL,
    /** A tool on an MCP server the company already runs. */
    MCP_TOOL
}
