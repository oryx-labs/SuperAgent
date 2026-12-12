package com.superagent.event.orgsync;

import com.fasterxml.jackson.databind.JsonNode;
import com.superagent.platform.integration.IntegrationService;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.superagent.event.orgsync.DirectoryHttp.enc;

/** DingTalk address book (legacy server API); the app needs the contact read permissions. */
@Component
class DingTalkDirectoryClient implements DirectoryClient {

    private static final String BASE = "https://oapi.dingtalk.com";
    private static final long ROOT = 1;

    @Override
    public String provider() {
        return IntegrationService.DINGTALK;
    }

    @Override
    public DirectorySnapshot fetch(IntegrationService integrations) throws IOException, InterruptedException {
        JsonNode auth = DirectoryHttp.get(BASE + "/gettoken?appkey="
                + enc(integrations.value(IntegrationService.DINGTALK, "clientId").orElseThrow()) + "&appsecret="
                + enc(integrations.value(IntegrationService.DINGTALK, "clientSecret").orElseThrow()), null);
        String token = auth.path("access_token").asText(null);
        if (token == null) {
            throw new IOException("DingTalk token failed: " + auth.path("errmsg").asText(""));
        }
        String q = "?access_token=" + enc(token);
        List<DirectorySnapshot.Dept> depts = new ArrayList<>();
        List<Long> queue = new ArrayList<>(List.of(ROOT));
        for (int i = 0; i < queue.size() && i < 5000; i++) {
            JsonNode r = DirectoryHttp.post(BASE + "/topapi/v2/department/listsub" + q, null, Map.of("dept_id", queue.get(i)));
            check(r);
            for (JsonNode d : r.path("result")) {
                long id = d.path("dept_id").asLong();
                long parent = d.path("parent_id").asLong(ROOT);
                depts.add(new DirectorySnapshot.Dept(String.valueOf(id), d.path("name").asText(String.valueOf(id)),
                        parent == ROOT ? null : String.valueOf(parent)));
                queue.add(id);
            }
        }
        Map<String, DirectorySnapshot.Person> people = new LinkedHashMap<>();
        for (long dept : queue) {
            long cursor = 0;
            for (int i = 0; i < 500; i++) {
                JsonNode r = DirectoryHttp.post(BASE + "/topapi/v2/user/list" + q, null,
                        Map.of("dept_id", dept, "cursor", cursor, "size", 100));
                check(r);
                for (JsonNode u : r.path("result").path("list")) {
                    String id = u.path("userid").asText();
                    List<String> in = new ArrayList<>();
                    u.path("dept_id_list").forEach(x -> in.add(x.asText()));
                    in.removeIf(x -> x.equals(String.valueOf(ROOT)));
                    String manager = u.path("manager_userid").asText(null);
                    people.putIfAbsent(id, new DirectorySnapshot.Person(id, u.path("name").asText(id),
                            u.path("email").asText(null), u.path("mobile").asText(null), u.path("title").asText(null),
                            in, manager == null || manager.isBlank() ? null : manager, true));
                }
                if (!r.path("result").path("has_more").asBoolean(false)) {
                    break;
                }
                cursor = r.path("result").path("next_cursor").asLong();
            }
        }
        return new DirectorySnapshot(depts, List.copyOf(people.values()));
    }

    private static void check(JsonNode r) throws IOException {
        if (r.path("errcode").asInt(0) != 0) {
            throw new IOException("DingTalk contact API: " + r.path("errmsg").asText(""));
        }
    }
}
