package com.superagent.platform.sms;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.sms.SmsConfig;
import com.superagent.core.sms.SmsException;
import com.superagent.core.sms.SmsException.Reason;
import com.superagent.core.sms.SmsResult;
import com.superagent.core.sms.SmsSender;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Huawei Cloud SMS (batch send v1, WSSE authentication). One attempt, 15 s, no retry.
 * Credentials never appear in exceptions.
 */
public class HuaweiSmsSender implements SmsSender {

    public interface Transport {
        String post(URI uri, Map<String, String> headers, String body) throws IOException, InterruptedException;
    }

    static final String DEFAULT_ENDPOINT = "https://smsapi.cn-north-4.myhuaweicloud.com:443";
    private static final String PATH = "/sms/batchSendSms/v1";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter WSSE_DATE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

    private final SmsConfig config;
    private final String endpoint;
    private final Transport transport;

    public HuaweiSmsSender(SmsConfig config) {
        this(config, DEFAULT_ENDPOINT, httpTransport());
    }

    public HuaweiSmsSender(SmsConfig config, String endpoint) {
        this(config, endpoint, httpTransport());
    }

    public HuaweiSmsSender(SmsConfig config, String endpoint, Transport transport) {
        this.config = config;
        this.endpoint = endpoint;
        this.transport = transport;
    }

    @Override
    public SmsResult send(String phone, String template, Map<String, String> variables) {
        String appKey = config.credentials().getOrDefault("appKey", "");
        String appSecret = config.credentials().getOrDefault("appSecret", "");
        String sender = config.credentials().getOrDefault("sender", "");

        List<String> paramValues = new ArrayList<>(variables.values());
        String templateParas = buildTemplateParas(paramValues);

        String formBody = buildFormBody(sender, normalizePhone(phone), template, templateParas, config.signName());

        String created = WSSE_DATE.format(Instant.now());
        String nonce = UUID.randomUUID().toString().replace("-", "");
        String wsse = buildWsse(appKey, appSecret, nonce, created);

        Map<String, String> headers = Map.of(
                "Authorization", "WSSE realm=\"SDP\",profile=\"UsernameToken\",type=\"Appkey\"",
                "X-WSSE", wsse,
                "Content-Type", "application/x-www-form-urlencoded");

        String responseBody;
        try {
            responseBody = transport.post(URI.create(endpoint + PATH), headers, formBody);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmsException(Reason.NETWORK, "请求被中断");
        } catch (IOException e) {
            throw new SmsException(Reason.NETWORK, null);
        }

        try {
            JsonNode resp = JSON.readTree(responseBody);
            String code = resp.path("code").asText("");
            if ("000000".equals(code)) {
                JsonNode results = resp.path("result");
                String smsMsgId = results.isArray() && results.size() > 0
                        ? results.get(0).path("smsMsgId").asText("") : "";
                return new SmsResult(smsMsgId);
            }
            throw map(code, resp.path("description").asText(""));
        } catch (IOException e) {
            throw new SmsException(Reason.UNKNOWN, "服务商返回了无法识别的内容");
        }
    }

    static SmsException map(String code, String description) {
        Reason reason;
        switch (code) {
            case "000001", "AP0001", "AP0002", "AP0003" -> reason = Reason.CREDENTIAL;
            case "000039", "000040" -> reason = Reason.SIGN_NOT_APPROVED;
            case "000041" -> reason = Reason.TEMPLATE_NOT_APPROVED;
            case "000003", "000004" -> reason = Reason.PHONE_FORMAT;
            case "000018", "000019", "000030" -> reason = Reason.RATE_LIMITED;
            default -> reason = Reason.UNKNOWN;
        }
        return new SmsException(reason, reason == Reason.UNKNOWN ? code + " " + description : null);
    }

    private static String buildFormBody(String sender, String to, String templateId,
                                        String templateParas, String signature) {
        StringBuilder sb = new StringBuilder();
        append(sb, "from", sender);
        append(sb, "to", to);
        append(sb, "templateId", templateId);
        if (templateParas != null && !templateParas.isEmpty()) append(sb, "templateParas", templateParas);
        if (signature != null && !signature.isEmpty()) append(sb, "signature", signature);
        return sb.toString();
    }

    private static void append(StringBuilder sb, String key, String value) {
        if (sb.length() > 0) sb.append('&');
        sb.append(URLEncoder.encode(key, StandardCharsets.UTF_8));
        sb.append('=');
        sb.append(URLEncoder.encode(value, StandardCharsets.UTF_8));
    }

    private static String buildTemplateParas(List<String> values) {
        if (values.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("[\"");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) sb.append("\",\"");
            sb.append(values.get(i).replace("\"", "\\\""));
        }
        sb.append("\"]");
        return sb.toString();
    }

    private static String buildWsse(String appKey, String appSecret, String nonce, String created) {
        byte[] digest = sha256(nonce + created + appSecret);
        String passwordDigest = Base64.getEncoder().encodeToString(digest);
        return String.format("UsernameToken Username=\"%s\",PasswordDigest=\"%s\",Nonce=\"%s\",Created=\"%s\"",
                appKey, passwordDigest, nonce, created);
    }

    private static byte[] sha256(String data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String normalizePhone(String phone) {
        if (phone.startsWith("+")) return phone;
        if (phone.startsWith("86") && phone.length() == 13) return "+" + phone;
        return "+86" + phone;
    }

    private static Transport httpTransport() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        return (uri, headers, body) -> {
            HttpRequest.Builder req = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(15))
                    .POST(HttpRequest.BodyPublishers.ofString(body));
            headers.forEach(req::header);
            return client.send(req.build(), HttpResponse.BodyHandlers.ofString()).body();
        };
    }
}
