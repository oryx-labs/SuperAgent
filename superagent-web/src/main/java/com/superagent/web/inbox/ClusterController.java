package com.superagent.web.inbox;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.inbox.EventClusterDto;
import com.superagent.api.inbox.EventDecisionDto;
import com.superagent.event.cluster.UserClusterService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** The signed-in user's event clusters: what arrived as one thing, its decision trail, and their corrections. */
@RestController
public class ClusterController {

    private final UserClusterService clusters;

    public ClusterController(UserClusterService clusters) {
        this.clusters = clusters;
    }

    @GetMapping(ApiPaths.INBOX + "/clusters")
    public ApiResponse<List<EventClusterDto>> list(@RequestParam(required = false) String state,
                                                   @RequestParam(defaultValue = "200") int limit,
                                                   Authentication auth) {
        return ApiResponse.ok(clusters.list(auth.getName(), state, limit));
    }

    @GetMapping(ApiPaths.INBOX + "/clusters/{id}")
    public ApiResponse<EventClusterDto> get(@PathVariable String id, Authentication auth) {
        return ApiResponse.ok(clusters.get(auth.getName(), id));
    }

    @GetMapping(ApiPaths.INBOX + "/clusters/{id}/decisions")
    public ApiResponse<List<EventDecisionDto>> decisions(@PathVariable String id, Authentication auth) {
        return ApiResponse.ok(clusters.decisions(auth.getName(), id));
    }

    @GetMapping(ApiPaths.INBOX + "/clusters/{id}/messages")
    public ApiResponse<List<String>> messages(@PathVariable String id, Authentication auth) {
        return ApiResponse.ok(clusters.messages(auth.getName(), id));
    }

    @PostMapping(ApiPaths.INBOX + "/clusters/{id}/noise")
    public ApiResponse<EventClusterDto> noise(@PathVariable String id, @RequestBody(required = false) Map<String, String> body,
                                              Authentication auth) {
        return ApiResponse.ok(clusters.noise(auth.getName(), id, body == null ? null : body.get("reason")));
    }

    @PostMapping(ApiPaths.INBOX + "/clusters/{id}/reopen")
    public ApiResponse<EventClusterDto> reopen(@PathVariable String id, @RequestBody(required = false) Map<String, String> body,
                                               Authentication auth) {
        return ApiResponse.ok(clusters.reopen(auth.getName(), id, body == null ? null : body.get("reason")));
    }

    @PostMapping(ApiPaths.INBOX + "/clusters/{id}/done")
    public ApiResponse<EventClusterDto> done(@PathVariable String id, @RequestBody(required = false) Map<String, String> body,
                                             Authentication auth) {
        return ApiResponse.ok(clusters.done(auth.getName(), id, body == null ? null : body.get("reason")));
    }

    @PostMapping(ApiPaths.INBOX + "/clusters/{id}/snooze")
    public ApiResponse<EventClusterDto> snooze(@PathVariable String id, @RequestBody(required = false) Map<String, String> body,
                                               Authentication auth) {
        int minutes = 60;
        if (body != null && body.get("minutes") != null) {
            try {
                minutes = Integer.parseInt(body.get("minutes").strip());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("minutes 必须是整数");
            }
        }
        return ApiResponse.ok(clusters.snooze(auth.getName(), id, minutes));
    }

    @PostMapping(ApiPaths.INBOX + "/clusters/{id}/merge")
    public ApiResponse<EventClusterDto> merge(@PathVariable String id, @RequestBody Map<String, String> body,
                                              Authentication auth) {
        String into = body == null ? null : body.get("into");
        if (into == null || into.isBlank()) {
            throw new IllegalArgumentException("合并需要指定目标事件 into");
        }
        return ApiResponse.ok(clusters.merge(auth.getName(), id, into.strip()));
    }

    @PostMapping(ApiPaths.INBOX + "/clusters/{id}/split")
    public ApiResponse<EventClusterDto> split(@PathVariable String id, @RequestBody Map<String, Object> body,
                                              Authentication auth) {
        Object raw = body == null ? null : body.get("messageIds");
        List<String> ids = raw instanceof List<?> list
                ? list.stream().filter(v -> v != null).map(Object::toString).toList() : List.of();
        return ApiResponse.ok(clusters.split(auth.getName(), id, ids));
    }
}
