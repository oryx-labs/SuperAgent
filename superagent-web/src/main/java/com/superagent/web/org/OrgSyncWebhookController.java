package com.superagent.web.org;

import com.superagent.api.ApiPaths;
import com.superagent.core.error.ForbiddenException;
import com.superagent.event.orgsync.OrgSyncWebhookService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * The directory change callback: {@code /api/v1/org-sync/callback/<provider>/<company>}. The suite calls back here
 * when someone joins, leaves or moves; the request is verified per provider and only wakes the company's sync up.
 */
@RestController
@RequestMapping(ApiPaths.ORG_SYNC_CALLBACK)
public class OrgSyncWebhookController {

    private final OrgSyncWebhookService webhooks;

    public OrgSyncWebhookController(OrgSyncWebhookService webhooks) {
        this.webhooks = webhooks;
    }

    @GetMapping(value = "/{provider}/{company}", produces = MediaType.TEXT_PLAIN_VALUE)
    public String verify(@PathVariable String provider, @PathVariable String company,
                         @RequestParam Map<String, String> query) {
        String answer = webhooks.verify(provider, company, query);
        if (answer == null) {
            throw new ForbiddenException("回调校验失败");
        }
        return answer;
    }

    @PostMapping(value = "/{provider}/{company}", produces = MediaType.TEXT_PLAIN_VALUE)
    public String receive(@PathVariable String provider, @PathVariable String company,
                          @RequestParam Map<String, String> query,
                          @RequestBody(required = false) String body) {
        return webhooks.receive(provider, company, query, body == null ? "" : body);
    }
}
