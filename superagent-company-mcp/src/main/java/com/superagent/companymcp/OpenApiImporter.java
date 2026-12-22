package com.superagent.companymcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.net.EgressDeniedException;
import com.superagent.core.net.EgressGuard;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads an OpenAPI 3.x or Swagger 2.0 document (JSON or YAML, pasted or fetched from an address) into candidate
 * operations for the company built-in MCP (docs/superagent-company-mcp.html §16.2): method, path, description,
 * a combined JSON Schema of the parameters with their locations ({@code x-locations}), and a default risk level
 * from the HTTP method. File upload / form submissions and non-object request bodies are skipped and reported.
 */
public final class OpenApiImporter {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> METHODS = Set.of("get", "put", "post", "delete", "options", "head", "patch");
    private static final int MAX_SPEC_BYTES = 2 * 1024 * 1024;

    private OpenApiImporter() {
    }

    /** One operation found in the document, ready to be saved as a tool. */
    public record Candidate(String key, String name, String description, String method, String path,
                            String paramsSchema, String risk) {
    }

    public record Result(List<Candidate> operations, List<String> warnings) {
    }

    /** Parses the document; a mistake in it is an {@link IllegalArgumentException} for the administrator. */
    public static Result parse(String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("请粘贴 OpenAPI / Swagger 文档，或填写文档地址");
        }
        JsonNode root = parseTree(content.strip());
        if (root == null || !root.isObject() || !root.path("paths").isObject()) {
            throw new IllegalArgumentException("不是有效的 OpenAPI / Swagger 文档（缺少 paths）");
        }
        List<Candidate> out = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<String> usedKeys = new HashSet<>();
        JsonNode paths = root.path("paths");
        for (Iterator<Map.Entry<String, JsonNode>> pit = paths.fields(); pit.hasNext(); ) {
            Map.Entry<String, JsonNode> pe = pit.next();
            String path = pe.getKey();
            JsonNode pathItem = resolve(pe.getValue(), root, 0);
            if (pathItem == null || !pathItem.isObject()) {
                continue;
            }
            for (Iterator<Map.Entry<String, JsonNode>> mit = pathItem.fields(); mit.hasNext(); ) {
                Map.Entry<String, JsonNode> me = mit.next();
                String method = me.getKey().toLowerCase(Locale.ROOT);
                if (!METHODS.contains(method)) {
                    continue;
                }
                JsonNode op = me.getValue();
                if (op == null || !op.isObject()) {
                    continue;
                }
                String reason = unsupportedReason(root, op);
                if (reason != null) {
                    warnings.add("已跳过 " + method.toUpperCase(Locale.ROOT) + " " + path + "：" + reason);
                    continue;
                }
                try {
                    out.add(candidate(root, path, method, op, usedKeys));
                } catch (IllegalArgumentException e) {
                    warnings.add("已跳过 " + method.toUpperCase(Locale.ROOT) + " " + path + "：" + e.getMessage());
                }
            }
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException("文档里没有可导入的 JSON 接口" + (warnings.isEmpty() ? "" : "（" + warnings.get(0) + "）"));
        }
        return new Result(out, warnings);
    }

    private static Candidate candidate(JsonNode root, String path, String method, JsonNode op, Set<String> usedKeys) {
        String operationId = op.path("operationId").asText("");
        String summary = op.path("summary").asText("").strip();
        String description = op.path("description").asText("").strip();
        String name = summary.isBlank() ? (operationId.isBlank() ? method.toUpperCase(Locale.ROOT) + " " + path : operationId)
                : summary;
        if (name.length() > 200) {
            name = name.substring(0, 200);
        }
        String desc = description.isBlank() || description.equals(summary) ? summary
                : summary.isBlank() ? description : summary + "\n" + description;
        if (desc.length() > 2000) {
            desc = desc.substring(0, 2000);
        }
        String schema = paramsSchema(root, path, method, op);
        String key = toolKey(operationId, method, path, usedKeys);
        return new Candidate(key, name, desc, method.toUpperCase(Locale.ROOT), path, schema, riskFor(method));
    }

    static String riskFor(String method) {
        return switch (method.toLowerCase(Locale.ROOT)) {
            case "get", "head", "options" -> "read";
            case "delete" -> "destructive";
            default -> "write";
        };
    }

    /** A reason the operation is not supported yet, or null. */
    private static String unsupportedReason(JsonNode root, JsonNode op) {
        JsonNode rb = resolve(op.path("requestBody"), root, 0);
        if (rb != null && rb.isObject()) {
            JsonNode content = rb.path("content");
            if (content.isObject()) {
                boolean json = false;
                for (Iterator<String> it = content.fieldNames(); it.hasNext(); ) {
                    String type = it.next().toLowerCase(Locale.ROOT);
                    if (type.contains("json")) {
                        json = true;
                    }
                    if (type.contains("multipart") || type.contains("form-urlencoded")) {
                        return "文件上传 / 表单提交暂不支持";
                    }
                }
                if (!json && content.size() > 0) {
                    return "只支持 application/json 请求体";
                }
            }
        }
        JsonNode params = op.path("parameters");
        if (params.isArray()) {
            for (JsonNode p : params) {
                JsonNode rp = resolve(p, root, 0);
                String in = rp.path("in").asText("");
                if ("formData".equals(in)) {
                    return "文件上传 / 表单提交暂不支持";
                }
                String type = rp.has("schema") ? rp.path("schema").path("type").asText("")
                        : rp.path("type").asText("");
                if ("file".equals(type) || "string".equals(type) && "binary".equals(rp.path("format").asText(""))
                        || "string".equals(type) && "binary".equals(rp.path("schema").path("format").asText(""))) {
                    return "文件上传暂不支持";
                }
            }
        }
        return null;
    }

    // --- parameters -> one JSON Schema with x-locations ---

    private static String paramsSchema(JsonNode root, String path, String method, JsonNode op) {
        ObjectNode schema = JSON.createObjectNode();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        ObjectNode locs = schema.putObject("x-locations");
        Set<String> required = new LinkedHashSet<>();

        // Path-level parameters first, the operation's own override them by name + location.
        Map<String, JsonNode> params = new LinkedHashMap<>();
        JsonNode pathItem = root.path("paths").path(path);
        for (JsonNode p : concat(pathItem.path("parameters"), op.path("parameters"))) {
            JsonNode rp = resolve(p, root, 0);
            if (rp == null || !rp.isObject()) {
                continue;
            }
            params.put(rp.path("in").asText("") + ":" + rp.path("name").asText(""), rp);
        }
        for (JsonNode param : params.values()) {
            String name = param.path("name").asText("");
            String in = param.path("in").asText("");
            if (name.isBlank()) {
                continue;
            }
            if ("body".equals(in)) {
                bodyProperties(root, param.path("schema"), props, locs, required);
                continue;
            }
            if (!Set.of("path", "query", "header").contains(in)) {
                continue;
            }
            JsonNode ps = param.has("schema") ? param.get("schema") : param;
            ObjectNode prop = cleanSchema(resolve(ps, root, 0));
            String pdesc = param.path("description").asText("");
            if (!pdesc.isBlank() && !prop.has("description")) {
                prop.put("description", pdesc);
            }
            props.set(name, prop);
            locs.put(name, in);
            if (param.path("required").asBoolean(false) || "path".equals(in)) {
                required.add(name);
            }
        }
        JsonNode rb = resolve(op.path("requestBody"), root, 0);
        if (rb != null && rb.isObject() && rb.path("content").isObject()) {
            JsonNode content = rb.path("content");
            JsonNode media = null;
            for (Iterator<Map.Entry<String, JsonNode>> it = content.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> e = it.next();
                if (e.getKey().toLowerCase(Locale.ROOT).contains("json")) {
                    media = e.getValue();
                    break;
                }
            }
            if (media != null) {
                bodyProperties(root, media.path("schema"), props, locs, required);
            }
        }
        if (!required.isEmpty()) {
            ArrayNode req = schema.putArray("required");
            required.forEach(req::add);
        }
        return schema.toString();
    }

    private static List<JsonNode> concat(JsonNode a, JsonNode b) {
        List<JsonNode> out = new ArrayList<>();
        if (a != null && a.isArray()) {
            a.forEach(out::add);
        }
        if (b != null && b.isArray()) {
            b.forEach(out::add);
        }
        return out;
    }

    /** An object request body: each property becomes one body field the model passes as an argument. */
    private static void bodyProperties(JsonNode root, JsonNode schemaNode, ObjectNode props, ObjectNode locs,
                                       Set<String> required) {
        JsonNode body = resolve(schemaNode, root, 0);
        if (body == null || !body.isObject()) {
            return;
        }
        JsonNode bodyProps = body.path("properties");
        if (bodyProps.isObject()) {
            for (Iterator<Map.Entry<String, JsonNode>> it = bodyProps.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> e = it.next();
                if (props.has(e.getKey())) {
                    continue;
                }
                props.set(e.getKey(), cleanSchema(resolve(e.getValue(), root, 1)));
                locs.put(e.getKey(), "body");
            }
            if (body.path("required").isArray()) {
                for (JsonNode r : body.path("required")) {
                    if (props.has(r.asText(""))) {
                        required.add(r.asText(""));
                    }
                }
            }
        }
    }

    /** Resolves {@code $ref} (and merges {@code allOf}); unresolved references become an empty object. */
    static JsonNode resolve(JsonNode node, JsonNode root, int depth) {
        if (node == null || depth > 8) {
            return node;
        }
        if (node.isObject() && node.path("$ref").isTextual()) {
            String ref = node.path("$ref").asText();
            if (!ref.startsWith("#/")) {
                return JSON.createObjectNode(); // external references are not fetched
            }
            JsonNode target = root;
            for (String seg : ref.substring(2).split("/")) {
                String s = seg.replace("~1", "/").replace("~0", "~");
                target = target == null ? null : target.get(s);
            }
            return target == null ? JSON.createObjectNode() : resolve(target, root, depth + 1);
        }
        if (node.isObject() && node.path("allOf").isArray()) {
            ObjectNode merged = JSON.createObjectNode();
            merged.put("type", "object");
            ObjectNode props = merged.putObject("properties");
            Set<String> required = new LinkedHashSet<>();
            for (JsonNode part : node.path("allOf")) {
                JsonNode r = resolve(part, root, depth + 1);
                if (r != null && r.path("properties").isObject()) {
                    for (Iterator<Map.Entry<String, JsonNode>> it = r.path("properties").fields(); it.hasNext(); ) {
                        Map.Entry<String, JsonNode> e = it.next();
                        props.set(e.getKey(), e.getValue());
                    }
                }
                if (r != null && r.path("required").isArray()) {
                    r.path("required").forEach(n -> required.add(n.asText("")));
                }
            }
            if (!required.isEmpty()) {
                ArrayNode req = merged.putArray("required");
                required.forEach(req::add);
            }
            String desc = node.path("description").asText("");
            if (!desc.isBlank()) {
                merged.put("description", desc);
            }
            return merged;
        }
        return node;
    }

    /** A schema the model sees: no vendor extensions, and a type when it can be inferred. */
    private static ObjectNode cleanSchema(JsonNode node) {
        JsonNode copy = node == null ? JSON.createObjectNode() : node.deepCopy();
        if (!copy.isObject()) {
            ObjectNode s = JSON.createObjectNode();
            s.put("type", "string");
            return s;
        }
        stripExtensions((ObjectNode) copy);
        ObjectNode out = (ObjectNode) copy;
        if (!out.has("type")) {
            if (out.has("properties")) {
                out.put("type", "object");
            } else if (out.has("items")) {
                out.put("type", "array");
            } else if (out.has("enum")) {
                out.put("type", "string");
            }
        }
        return out;
    }

    private static void stripExtensions(ObjectNode node) {
        List<String> drop = new ArrayList<>();
        for (Iterator<String> it = node.fieldNames(); it.hasNext(); ) {
            String k = it.next();
            if (k.startsWith("x-") || "$ref".equals(k) || "xml".equals(k) || "externalDocs".equals(k)) {
                drop.add(k);
            }
        }
        drop.forEach(node::remove);
        for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext(); ) {
            JsonNode v = it.next().getValue();
            if (v.isObject()) {
                stripExtensions((ObjectNode) v);
            } else if (v.isArray()) {
                for (JsonNode item : v) {
                    if (item.isObject()) {
                        stripExtensions((ObjectNode) item);
                    }
                }
            }
        }
    }

    // --- tool names ---

    static String toolKey(String operationId, String method, String path, Set<String> used) {
        String base = operationId == null || operationId.isBlank()
                ? method.toLowerCase(Locale.ROOT) + "_" + pathSegments(path) : toSnake(operationId.strip());
        base = sanitize(base);
        if (base.length() < 2) {
            base = method.toLowerCase(Locale.ROOT) + "_tool";
        }
        if (!Character.isLetter(base.charAt(0))) {
            base = "t_" + base;
        }
        if (base.length() > 60) {
            base = base.substring(0, 60).replaceAll("_+$", "");
        }
        String key = base;
        int n = 2;
        while (used.contains(key)) {
            key = base + "_" + (n++);
        }
        used.add(key);
        return key;
    }

    private static String pathSegments(String path) {
        StringBuilder sb = new StringBuilder();
        for (String seg : path.split("/")) {
            if (seg.isBlank()) {
                continue;
            }
            String s = seg.startsWith("{") && seg.endsWith("}") ? "by_" + seg.substring(1, seg.length() - 1) : seg;
            if (sb.length() > 0) {
                sb.append('_');
            }
            sb.append(s);
        }
        return sb.toString();
    }

    static String toSnake(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isUpperCase(c) && i > 0 && (Character.isLowerCase(s.charAt(i - 1))
                    || Character.isDigit(s.charAt(i - 1)))) {
                sb.append('_');
            }
            sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    private static String sanitize(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "")
                .replaceAll("_+", "_");
    }

    // --- reading the document ---

    static JsonNode parseTree(String text) {
        if (text.startsWith("{") || text.startsWith("[")) {
            try {
                return JSON.readTree(text);
            } catch (IOException e) {
                throw new IllegalArgumentException("文档不是合法的 JSON：" + e.getMessage());
            }
        }
        try {
            Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
            Object loaded = yaml.load(text);
            return loaded == null ? null : JSON.valueToTree(loaded);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("文档不是合法的 YAML：" + e.getMessage());
        }
    }

    /**
     * Fetches a document from an address, with the same outbound checks as any other configured endpoint: https
     * and a public address unless the system allows internal ones, no redirects, a timeout and a size cap.
     */
    public static String fetch(String url, boolean allowPrivate) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("请填写 OpenAPI 文档地址");
        }
        URI uri;
        try {
            uri = (allowPrivate ? EgressGuard.ANY : EgressGuard.PUBLIC_ONLY).check(url.strip());
        } catch (EgressDeniedException e) {
            throw new IllegalArgumentException("文档地址不可用：" + e.getMessage());
        }
        if (!allowPrivate && !"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("文档地址必须使用 https（或在系统配置里设置 allowPrivate）");
        }
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json, application/yaml, text/yaml, */*").GET().build();
        HttpResponse<InputStream> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (java.net.http.HttpTimeoutException e) {
            throw new IllegalArgumentException("获取文档超时");
        } catch (IOException e) {
            throw new IllegalArgumentException("无法获取文档");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalArgumentException("获取文档被中断");
        }
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes(MAX_SPEC_BYTES + 1);
            if (bytes.length > MAX_SPEC_BYTES) {
                throw new IllegalArgumentException("文档过大（最多 2 MB）");
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalArgumentException("文档地址返回 HTTP " + response.statusCode());
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalArgumentException("读取文档失败");
        }
    }
}
