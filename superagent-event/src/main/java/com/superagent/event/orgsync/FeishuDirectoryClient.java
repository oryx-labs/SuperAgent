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

/** Feishu / Lark contact API; the app needs the contact read permissions over the whole company. */
@Component
class FeishuDirectoryClient implements DirectoryClient {

    @Override
    public String provider() {
        return IntegrationService.FEISHU;
    }

    @Override
    public DirectorySnapshot fetch(IntegrationService integrations) throws IOException, InterruptedException {
        String domain = integrations.value(IntegrationService.FEISHU, "domain").orElse("feishu");
        String base = IntegrationService.FEISHU_DOMAIN_LARK.equals(domain) ? "https://open.larksuite.com" : "https://open.feishu.cn";
        JsonNode auth = DirectoryHttp.post(base + "/open-apis/auth/v3/tenant_access_token/internal", null, Map.of(
                "app_id", integrations.value(IntegrationService.FEISHU, "appId").orElseThrow(),
                "app_secret", integrations.value(IntegrationService.FEISHU, "appSecret").orElseThrow()));
        String token = auth.path("tenant_access_token").asText(null);
        if (token == null) {
            throw new IOException("Feishu token failed: " + auth.path("msg").asText(""));
        }
        List<DirectorySnapshot.Dept> depts = new ArrayList<>();
        List<String> ids = new ArrayList<>(List.of("0"));
        for (JsonNode d : pages(base + "/open-apis/contact/v3/departments/0/children?fetch_child=true&page_size=50"
                + "&department_id_type=open_department_id", token)) {
            String id = d.path("open_department_id").asText();
            String parent = d.path("parent_department_id").asText("0");
            depts.add(new DirectorySnapshot.Dept(id, d.path("name").asText(id), "0".equals(parent) ? null : parent));
            ids.add(id);
        }
        Map<String, DirectorySnapshot.Person> people = new LinkedHashMap<>();
        for (String dept : ids) {
            for (JsonNode u : pages(base + "/open-apis/contact/v3/users/find_by_department?page_size=50"
                    + "&department_id_type=open_department_id&user_id_type=open_id&department_id=" + enc(dept), token)) {
                String id = u.path("open_id").asText();
                List<String> in = new ArrayList<>();
                u.path("department_ids").forEach(x -> in.add(x.asText()));
                String leader = u.path("leader_user_id").asText(null);
                people.putIfAbsent(id, new DirectorySnapshot.Person(id, u.path("name").asText(id),
                        u.path("email").asText(null), u.path("mobile").asText(null), u.path("job_title").asText(null),
                        in, leader == null || leader.isBlank() ? null : leader,
                        !u.path("status").path("is_resigned").asBoolean(false)));
            }
        }
        return new DirectorySnapshot(depts, List.copyOf(people.values()));
    }

    private static List<JsonNode> pages(String url, String token) throws IOException, InterruptedException {
        List<JsonNode> out = new ArrayList<>();
        String page = "";
        for (int i = 0; i < 500; i++) {
            JsonNode r = DirectoryHttp.get(url + (page.isEmpty() ? "" : "&page_token=" + enc(page)), token);
            if (r.path("code").asInt(0) != 0) {
                throw new IOException("Feishu contact API: " + r.path("msg").asText(""));
            }
            r.path("data").path("items").forEach(out::add);
            if (!r.path("data").path("has_more").asBoolean(false)) {
                break;
            }
            page = r.path("data").path("page_token").asText("");
        }
        return out;
    }
}
