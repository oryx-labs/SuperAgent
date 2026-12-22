package com.superagent.companymcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Turns one curl example (docs/superagent-company-mcp.html §3.1: "从 curl 示例创建") into a candidate operation:
 * method, path (relative to the system's address), and a parameter schema from the query string, headers and JSON
 * or form body, with each field's location ({@code x-locations}). Credentials and content headers are left out.
 */
public final class CurlImporter {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> SKIP_HEADERS = Set.of("authorization", "content-type", "content-length",
            "accept", "accept-encoding", "user-agent", "host", "connection", "cookie");

    private CurlImporter() {
    }

    public static OpenApiImporter.Result parse(String curl, String baseUrl) {
        if (curl == null || curl.isBlank()) {
            throw new IllegalArgumentException("请粘贴一条 curl 命令");
        }
        List<String> tokens = tokens(curl);
        if (tokens.isEmpty() || !"curl".equalsIgnoreCase(tokens.get(0))) {
            throw new IllegalArgumentException("内容要以 curl 开头");
        }
        String method = null;
        String url = null;
        String data = null;
        boolean get = false;
        boolean head = false;
        boolean form = false;
        List<String> warnings = new ArrayList<>();
        Map<String, String> headers = new LinkedHashMap<>();
        for (int i = 1; i < tokens.size(); i++) {
            String t = tokens.get(i);
            if (t.equals("--url")) {
                url = next(tokens, ++i, "--url");
            } else if (t.equals("-X") || t.equals("--request")) {
                method = next(tokens, ++i, t).toUpperCase(Locale.ROOT);
            } else if (t.startsWith("-X") && t.length() > 2) {
                method = t.substring(2).toUpperCase(Locale.ROOT);
            } else if (t.equals("-H") || t.equals("--header")) {
                String h = next(tokens, ++i, t);
                int colon = h.indexOf(':');
                if (colon > 0) {
                    headers.put(h.substring(0, colon).strip(), h.substring(colon + 1).strip());
                }
            } else if (t.equals("-d") || t.equals("--data") || t.equals("--data-raw") || t.equals("--data-binary")
                    || t.equals("--data-ascii") || t.equals("--data-urlencode")) {
                String v = next(tokens, ++i, t);
                data = data == null ? v : data + "&" + v;
            } else if (t.equals("-G") || t.equals("--get")) {
                get = true;
            } else if (t.equals("-I") || t.equals("--head")) {
                head = true;
            } else if (t.equals("-F") || t.equals("--form")) {
                form = true;
                next(tokens, ++i, t);
            } else if (t.equals("-u") || t.equals("--user") || t.equals("-b") || t.equals("--cookie")
                    || t.equals("-A") || t.equals("--user-agent") || t.equals("-e") || t.equals("--referer")
                    || t.equals("-o") || t.equals("--output") || t.equals("-m") || t.equals("--max-time")
                    || t.equals("--connect-timeout") || t.equals("-x") || t.equals("--proxy")
                    || t.equals("-w") || t.equals("--write-out") || t.equals("-c") || t.equals("--cookie-jar")
                    || t.equals("--retry") || t.equals("--resolve") || t.equals("-T") || t.equals("--upload-file")) {
                next(tokens, ++i, t); // options whose value is not part of the request
            } else if (t.startsWith("-")) {
                // flags such as -s, -k, -L, -i, -v, --compressed, --globoff
            } else if (url == null) {
                url = t;
            }
        }
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("curl 里没有地址（http:// 或 https://）");
        }
        if (form) {
            throw new IllegalArgumentException("暂不支持 -F 表单上传，请用 JSON 的 curl 示例或手动填写");
        }
        URI u;
        try {
            // Path templates like {id} are not legal URI characters; encode the braces while parsing.
            u = URI.create(url.replace("{", "%7B").replace("}", "%7D"));
        } catch (Exception e) {
            throw new IllegalArgumentException("curl 里的地址不合法：" + url);
        }
        if (u.getScheme() == null || u.getHost() == null) {
            throw new IllegalArgumentException("curl 里的地址要以 http:// 或 https:// 开头");
        }
        String m = method != null ? method : get ? "GET" : data != null ? "POST" : head ? "HEAD" : "GET";
        if (!Set.of("GET", "POST", "PUT", "PATCH", "DELETE").contains(m)) {
            throw new IllegalArgumentException("只支持 GET / POST / PUT / PATCH / DELETE，这里是 " + m);
        }
        String path = path(u, baseUrl, warnings);
        ObjectNode schema = JSON.createObjectNode();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        ObjectNode locs = schema.putObject("x-locations");
        ArrayNode required = schema.putArray("required");

        // Path placeholders the example already has ({id}): string path parameters.
        java.util.regex.Matcher ph = java.util.regex.Pattern.compile("\\{([A-Za-z0-9_]+)\\}").matcher(path);
        while (ph.find()) {
            String name = ph.group(1);
            props.putObject(name).put("type", "string");
            locs.put(name, "path");
            required.add(name);
        }
        if (u.getRawQuery() != null && !u.getRawQuery().isBlank()) {
            for (String[] kv : pairs(u.getRawQuery())) {
                addQuery(props, locs, kv[0], kv[1]);
            }
        }
        if (data != null) {
            if (get) {
                for (String[] kv : pairs(data)) {
                    addQuery(props, locs, kv[0], kv[1]);
                }
            } else if (data.strip().startsWith("{") || data.strip().startsWith("[")) {
                try {
                    JsonNode body = JSON.readTree(data);
                    if (body.isObject()) {
                        body.fields().forEachRemaining(e -> {
                            props.set(e.getKey(), infer(e.getValue()));
                            locs.put(e.getKey(), "body");
                        });
                    } else {
                        props.set("body", infer(body));
                        locs.put("body", "body");
                    }
                } catch (Exception e) {
                    throw new IllegalArgumentException("curl 的 -d 不是合法的 JSON：" + e.getMessage());
                }
            } else {
                for (String[] kv : pairs(data)) {
                    props.putObject(kv[0]).put("type", "string");
                    locs.put(kv[0], "body");
                }
            }
        }
        for (Map.Entry<String, String> h : headers.entrySet()) {
            if (SKIP_HEADERS.contains(h.getKey().toLowerCase(Locale.ROOT))) {
                continue;
            }
            props.putObject(h.getKey()).put("type", "string").put("description", "请求头");
            locs.put(h.getKey(), "header");
        }
        if (props.isEmpty()) {
            schema.remove("properties");
            schema.remove("x-locations");
        }
        if (required.isEmpty()) {
            schema.remove("required");
        }
        String key = OpenApiImporter.toolKey(null, m, path, new HashSet<>());
        OpenApiImporter.Candidate c = new OpenApiImporter.Candidate(key, m + " " + path,
                "从 curl 示例生成：" + m + " " + path, m, path, schema.toString(),
                OpenApiImporter.riskFor(m));
        return new OpenApiImporter.Result(List.of(c), warnings);
    }

    private static void addQuery(ObjectNode props, ObjectNode locs, String name, String value) {
        if (props.has(name) && "array".equals(props.path(name).path("type").asText())) {
            return;
        }
        if (props.has(name)) {
            ObjectNode arr = JSON.createObjectNode();
            arr.put("type", "array");
            arr.putObject("items").put("type", "string");
            props.set(name, arr);
        } else {
            props.putObject(name).put("type", "string");
        }
        locs.put(name, "query");
    }

    private static ObjectNode infer(JsonNode v) {
        ObjectNode n = JSON.createObjectNode();
        if (v == null || v.isNull()) {
            n.put("type", "string");
        } else if (v.isBoolean()) {
            n.put("type", "boolean");
        } else if (v.isIntegralNumber()) {
            n.put("type", "integer");
        } else if (v.isNumber()) {
            n.put("type", "number");
        } else if (v.isArray()) {
            n.put("type", "array");
        } else if (v.isObject()) {
            n.put("type", "object");
        } else {
            n.put("type", "string");
        }
        return n;
    }

    private static List<String[]> pairs(String raw) {
        List<String[]> out = new ArrayList<>();
        for (String part : raw.split("&")) {
            if (part.isBlank()) {
                continue;
            }
            int eq = part.indexOf('=');
            String k = eq < 0 ? part : part.substring(0, eq);
            String v = eq < 0 ? "" : part.substring(eq + 1);
            out.add(new String[]{dec(k), dec(v)});
        }
        return out;
    }

    private static String dec(String s) {
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return s;
        }
    }

    /** The path relative to the system's base address; the whole path when the host differs (and say so). */
    private static String path(URI u, String baseUrl, List<String> warnings) {
        String path = u.getPath() == null || u.getPath().isEmpty() ? "/" : u.getPath();
        if (baseUrl == null || baseUrl.isBlank()) {
            return path;
        }
        try {
            URI b = URI.create(baseUrl);
            String origin = (b.getScheme() + "://" + b.getRawAuthority()).toLowerCase(Locale.ROOT);
            String theirs = (u.getScheme() + "://" + u.getRawAuthority()).toLowerCase(Locale.ROOT);
            if (!origin.equals(theirs)) {
                warnings.add("curl 的地址和系统地址的主机不同，只取路径部分");
                return path;
            }
            String bp = b.getPath() == null ? "" : b.getPath();
            while (bp.endsWith("/")) {
                bp = bp.substring(0, bp.length() - 1);
            }
            if (!bp.isEmpty() && (path.equals(bp) || path.startsWith(bp + "/"))) {
                String rest = path.substring(bp.length());
                return rest.isEmpty() ? "/" : rest;
            }
            return path;
        } catch (Exception e) {
            return path;
        }
    }

    private static String next(List<String> tokens, int i, String opt) {
        if (i >= tokens.size()) {
            throw new IllegalArgumentException(opt + " 后面缺少内容");
        }
        return tokens.get(i);
    }

    private static List<String> tokens(String curl) {
        String s = curl.replace("\\\r\n", " ").replace("\\\n", " ").strip();
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean has = false;
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                if (has) {
                    out.add(cur.toString());
                    cur.setLength(0);
                    has = false;
                }
                i++;
            } else if (c == '\'') {
                int end = s.indexOf('\'', i + 1);
                if (end < 0) {
                    throw new IllegalArgumentException("curl 里的单引号没有闭合");
                }
                cur.append(s, i + 1, end);
                has = true;
                i = end + 1;
            } else if (c == '"') {
                i++;
                while (i < s.length() && s.charAt(i) != '"') {
                    char ch = s.charAt(i);
                    if (ch == '\\' && i + 1 < s.length()) {
                        char n = s.charAt(i + 1);
                        cur.append(n == 'n' ? '\n' : n == 't' ? '\t' : n);
                        i += 2;
                    } else {
                        cur.append(ch);
                        i++;
                    }
                }
                if (i >= s.length()) {
                    throw new IllegalArgumentException("curl 里的双引号没有闭合");
                }
                i++;
                has = true;
            } else if (c == '\\' && i + 1 < s.length()) {
                cur.append(s.charAt(i + 1));
                has = true;
                i += 2;
            } else {
                cur.append(c);
                has = true;
                i++;
            }
        }
        if (has) {
            out.add(cur.toString());
        }
        return out;
    }
}
