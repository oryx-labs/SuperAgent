package com.superagent.event.orgsync;

import com.fasterxml.jackson.databind.JsonNode;
import com.superagent.platform.integration.IntegrationService;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static com.superagent.event.orgsync.DirectoryHttp.enc;

/** WeCom address book; the secret used must be allowed to read the whole contact list. */
@Component
class WeComDirectoryClient implements DirectoryClient {

    private static final String BASE = "https://qyapi.weixin.qq.com/cgi-bin";
    private static final int ROOT = 1;
    private static final int LEFT = 4;

    @Override
    public String provider() {
        return IntegrationService.WECOM;
    }

    @Override
    public DirectorySnapshot fetch(IntegrationService integrations) throws IOException, InterruptedException {
        JsonNode auth = DirectoryHttp.get(BASE + "/gettoken?corpid="
                + enc(integrations.value(IntegrationService.WECOM, "corpId").orElseThrow()) + "&corpsecret="
                + enc(integrations.value(IntegrationService.WECOM, "secret").orElseThrow()), null);
        String token = auth.path("access_token").asText(null);
        if (token == null) {
            throw new IOException("WeCom token failed: " + auth.path("errmsg").asText(""));
        }
        JsonNode d = DirectoryHttp.get(BASE + "/department/list?access_token=" + enc(token), null);
        check(d);
        List<DirectorySnapshot.Dept> depts = new ArrayList<>();
        for (JsonNode n : d.path("department")) {
            int id = n.path("id").asInt();
            if (id == ROOT) {
                continue;
            }
            int parent = n.path("parentid").asInt();
            depts.add(new DirectorySnapshot.Dept(String.valueOf(id), n.path("name").asText(String.valueOf(id)),
                    parent == ROOT || parent == 0 ? null : String.valueOf(parent)));
        }
        JsonNode u = DirectoryHttp.get(BASE + "/user/list?fetch_child=1&department_id=" + ROOT + "&access_token="
                + enc(token), null);
        check(u);
        List<DirectorySnapshot.Person> people = new ArrayList<>();
        for (JsonNode n : u.path("userlist")) {
            List<String> in = new ArrayList<>();
            String main = n.path("main_department").asText("");
            if (!main.isEmpty()) {
                in.add(main);
            }
            n.path("department").forEach(x -> {
                if (!in.contains(x.asText())) {
                    in.add(x.asText());
                }
            });
            in.removeIf(x -> x.equals(String.valueOf(ROOT)));
            String leader = n.path("direct_leader").isArray() && n.path("direct_leader").size() > 0
                    ? n.path("direct_leader").get(0).asText() : null;
            people.add(new DirectorySnapshot.Person(n.path("userid").asText(), n.path("name").asText(),
                    n.path("email").asText(null), n.path("mobile").asText(null), n.path("position").asText(null), in,
                    leader == null || leader.isBlank() ? null : leader, n.path("status").asInt(1) != LEFT));
        }
        return new DirectorySnapshot(depts, people);
    }

    private static void check(JsonNode r) throws IOException {
        if (r.path("errcode").asInt(0) != 0) {
            throw new IOException("WeCom contact API: " + r.path("errmsg").asText(""));
        }
    }
}
