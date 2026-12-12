package com.superagent.web.channel;

import com.superagent.api.ApiPaths;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.error.NotFoundException;
import com.superagent.event.channel.ChannelWebhook;
import com.superagent.event.channel.ChannelWebhookRegistry;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * One callback URL shape for every channel that uses a webhook: {@code /api/v1/channels/<channel>/callback/<company>}.
 * The path names the channel and the company; the channel verifies the request itself (signature, timestamp, nonce,
 * decryption) and answers at once. A channel that is not wired up answers 404, so a probe learns nothing.
 */
@RestController
@RequestMapping(ApiPaths.CHANNELS)
public class ChannelWebhookController {

    private final ChannelWebhookRegistry webhooks;

    public ChannelWebhookController(ChannelWebhookRegistry webhooks) {
        this.webhooks = webhooks;
    }

    @GetMapping(value = "/{channel}/callback/{company}", produces = MediaType.TEXT_PLAIN_VALUE)
    public String verify(@PathVariable String channel, @PathVariable String company,
                         @RequestParam Map<String, String> query) {
        String answer = webhook(channel).verify(company, query);
        if (answer == null) {
            throw new ForbiddenException("回调校验失败");
        }
        return answer;
    }

    @PostMapping(value = "/{channel}/callback/{company}", produces = MediaType.TEXT_PLAIN_VALUE)
    public String receive(@PathVariable String channel, @PathVariable String company,
                          @RequestParam Map<String, String> query,
                          @RequestHeader Map<String, String> headers,
                          @RequestBody(required = false) String body) {
        return webhook(channel).receive(company, query, headers, body == null ? "" : body);
    }

    private ChannelWebhook webhook(String channel) {
        return webhooks.get(channel).orElseThrow(() -> new NotFoundException("未知的消息渠道：" + channel));
    }
}
