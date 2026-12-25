package com.superagent.platform.sms;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.sms.SmsConfig;
import com.superagent.core.sms.SmsException;
import com.superagent.core.sms.SmsException.Reason;
import com.superagent.core.sms.SmsResult;
import com.superagent.core.sms.SmsSender;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

/**
 * Twilio SMS adapter. Uses Twilio REST API v2 with per-instance HTTP Basic Auth — no global Twilio.init().
 * Template params are substituted into the message body via ${key} or {key} placeholders.
 */
public class TwilioSmsSender implements SmsSender {

    @FunctionalInterface
    interface Transport {
        String post(URI uri, Map<String, String> headers, String body) throws IOException;
    }

    static final String API_BASE = "https://api.twilio.com/2010-04-01/Accounts/";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final SmsConfig config;
    private final String endpoint;
    private final Transport transport;

    public TwilioSmsSender(SmsConfig config) {
        this(config, API_BASE, httpTransport());
    }

    TwilioSmsSender(SmsConfig config, String endpoint, Transport transport) {
        this.config = config;
        this.endpoint = endpoint;
        this.transport = transport;
    }

    private static Transport httpTransport() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        return (uri, headers, body) -> {
            HttpRequest.Builder req = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(30))
                    .POST(HttpRequest.BodyPublishers.ofString(body));
            headers.forEach(req::header);
            try {
                HttpResponse<String> resp = client.send(req.build(), HttpResponse.BodyHandlers.ofString());
                return resp.body();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
        };
    }

    @Override
    public SmsResult send(String phone, String template, Map<String, String> variables) {
        String accountSid = config.credentials().getOrDefault("accountSid", "");
        String authToken = config.credentials().getOrDefault("authToken", "");
        String from = config.credentials().getOrDefault("fromNumber", "");
        String body = fillTemplate(template, variables);

        String formBody = "To=" + urlEncode(phone) + "&From=" + urlEncode(from) + "&Body=" + urlEncode(body);
        String credential = Base64.getEncoder().encodeToString((accountSid + ":" + authToken).getBytes(StandardCharsets.UTF_8));
        URI uri = URI.create(endpoint + accountSid + "/Messages.json");

        Map<String, String> headers = Map.of(
                "Authorization", "Basic " + credential,
                "Content-Type", "application/x-www-form-urlencoded");

        try {
            String responseBody = transport.post(uri, headers, formBody);
            return parseResponse(responseBody);
        } catch (SmsException e) {
            throw e;
        } catch (IOException e) {
            throw new SmsException(Reason.NETWORK, null);
        }
    }

    private static SmsResult parseResponse(String responseBody) throws IOException {
        JsonNode root = JSON.readTree(responseBody);
        if (root.has("code") && root.has("message")) {
            int code = root.get("code").asInt(0);
            String message = root.path("message").asText();
            throw mapTwilioError(code, message);
        }
        String sid = root.path("sid").asText(null);
        String status = root.path("status").asText("");
        if ("failed".equals(status) || "undelivered".equals(status)) {
            int code = root.path("error_code").asInt(0);
            String message = root.path("error_message").asText();
            throw mapTwilioError(code, message);
        }
        return new SmsResult(sid == null ? "" : sid);
    }

    private static String fillTemplate(String template, Map<String, String> variables) {
        String result = template;
        for (Map.Entry<String, String> e : variables.entrySet()) {
            result = result.replace("${" + e.getKey() + "}", e.getValue());
            result = result.replace("{" + e.getKey() + "}", e.getValue());
        }
        return result;
    }

    private static String urlEncode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static SmsException mapTwilioError(int code, String message) {
        Reason reason;
        if (code == 20003 || code == 20008 || code == 20426) {
            reason = Reason.CREDENTIAL;
        } else if (code == 21211 || code == 21614 || code == 21612 || code == 30008 || code == 30006) {
            reason = Reason.PHONE_FORMAT;
        } else if (code == 20429) {
            reason = Reason.RATE_LIMITED;
        } else if (code == 21606 || code == 21408) {
            reason = Reason.SIGN_NOT_APPROVED;
        } else {
            reason = Reason.UNKNOWN;
        }
        return new SmsException(reason, reason == Reason.UNKNOWN ? "Twilio error " + code + ": " + message : null);
    }
}
