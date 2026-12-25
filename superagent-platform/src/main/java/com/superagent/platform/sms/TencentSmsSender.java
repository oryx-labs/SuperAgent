package com.superagent.platform.sms;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.superagent.core.sms.SmsConfig;
import com.superagent.core.sms.SmsException;
import com.superagent.core.sms.SmsException.Reason;
import com.superagent.core.sms.SmsResult;
import com.superagent.core.sms.SmsSender;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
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
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Tencent Cloud SMS (SendSms, API v3, TC3-HMAC-SHA256). One attempt, 15 s, no retry.
 * The signed URL and credentials never appear in exceptions.
 */
public class TencentSmsSender implements SmsSender {

    public interface Transport {
        String post(URI uri, Map<String, String> headers, String body) throws IOException, InterruptedException;
    }

    static final String ENDPOINT = "https://sms.tencentcloudapi.com/";
    private static final String HOST = "sms.tencentcloudapi.com";
    private static final String ACTION = "SendSms";
    private static final String VERSION = "2021-01-11";
    private static final String ALGORITHM = "TC3-HMAC-SHA256";
    private static final String SERVICE = "sms";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final SmsConfig config;
    private final String endpoint;
    private final Transport transport;

    public TencentSmsSender(SmsConfig config) {
        this(config, ENDPOINT, httpTransport());
    }

    public TencentSmsSender(SmsConfig config, String endpoint, Transport transport) {
        this.config = config;
        this.endpoint = endpoint;
        this.transport = transport;
    }

    @Override
    public SmsResult send(String phone, String template, Map<String, String> variables) {
        String secretId = config.credentials().getOrDefault("secretId", "");
        String secretKey = config.credentials().getOrDefault("secretKey", "");
        String sdkAppId = config.credentials().getOrDefault("sdkAppId", "");
        String region = config.credentials().getOrDefault("region", "ap-guangzhou");

        List<String> paramSet = new ArrayList<>(variables.values());
        String requestBody;
        try {
            var node = JSON.createObjectNode();
            node.put("SmsSdkAppId", sdkAppId);
            node.put("SignName", config.signName());
            node.put("TemplateId", template);
            ArrayNode arr = node.putArray("PhoneNumberSet");
            arr.add(normalizePhone(phone));
            ArrayNode params = node.putArray("TemplateParamSet");
            paramSet.forEach(params::add);
            requestBody = JSON.writeValueAsString(node);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }

        long timestamp = Instant.now().getEpochSecond();
        String date = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC)
                .format(Instant.ofEpochSecond(timestamp));

        String payloadHash = sha256Hex(requestBody);
        String canonicalHeaders = "content-type:application/json; charset=utf-8\nhost:" + HOST + "\n";
        String signedHeaders = "content-type;host";
        String canonicalRequest = "POST\n/\n\n" + canonicalHeaders + "\n" + signedHeaders + "\n" + payloadHash;

        String credentialScope = date + "/" + SERVICE + "/tc3_request";
        String stringToSign = ALGORITHM + "\n" + timestamp + "\n" + credentialScope + "\n" + sha256Hex(canonicalRequest);

        byte[] secretDate = hmacSha256(("TC3" + secretKey).getBytes(StandardCharsets.UTF_8), date);
        byte[] secretSvc = hmacSha256(secretDate, SERVICE);
        byte[] secretSigning = hmacSha256(secretSvc, "tc3_request");
        String signature = HexFormat.of().formatHex(hmacSha256(secretSigning, stringToSign));

        String authorization = ALGORITHM + " Credential=" + secretId + "/" + credentialScope
                + ", SignedHeaders=" + signedHeaders + ", Signature=" + signature;

        Map<String, String> headers = Map.of(
                "Content-Type", "application/json; charset=utf-8",
                "X-TC-Action", ACTION,
                "X-TC-Version", VERSION,
                "X-TC-Timestamp", String.valueOf(timestamp),
                "X-TC-Region", region,
                "Authorization", authorization);

        String responseBody;
        try {
            responseBody = transport.post(URI.create(endpoint), headers, requestBody);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmsException(Reason.NETWORK, "请求被中断");
        } catch (IOException e) {
            throw new SmsException(Reason.NETWORK, null);
        }

        try {
            JsonNode resp = JSON.readTree(responseBody).path("Response");
            JsonNode error = resp.path("Error");
            if (!error.isMissingNode() && !error.isNull()) {
                String code = error.path("Code").asText("");
                String msg = error.path("Message").asText("");
                throw map(code, msg);
            }
            JsonNode statusSet = resp.path("SendStatusSet");
            if (statusSet.isArray() && statusSet.size() > 0) {
                JsonNode first = statusSet.get(0);
                String code = first.path("Code").asText("");
                if (!"Ok".equalsIgnoreCase(code)) {
                    throw map(code, first.path("Message").asText(""));
                }
                return new SmsResult(first.path("SerialNo").asText(""));
            }
            return new SmsResult("");
        } catch (IOException e) {
            throw new SmsException(Reason.UNKNOWN, "服务商返回了无法识别的内容");
        }
    }

    static SmsException map(String code, String message) {
        Reason reason;
        if (code.startsWith("AuthFailure") || code.equals("InvalidParameter.AppidOrBizid")) {
            reason = Reason.CREDENTIAL;
        } else if (code.equals("FailedOperation.SignatureIncorrectOrUnapproved")
                || code.equals("FailedOperation.ContainsIllegalContent")) {
            reason = Reason.SIGN_NOT_APPROVED;
        } else if (code.equals("FailedOperation.TemplateIncorrectOrUnapproved")) {
            reason = Reason.TEMPLATE_NOT_APPROVED;
        } else if (code.equals("FailedOperation.PhoneNumberOnBlacklist")
                || code.startsWith("InvalidParameterValue.IncorrectPhoneNumber")
                || code.equals("InvalidParameterValue.PhoneNumberInBlacklist")) {
            reason = Reason.PHONE_FORMAT;
        } else if (code.startsWith("LimitExceeded")) {
            reason = Reason.RATE_LIMITED;
        } else if (code.equals("FailedOperation.InsufficientBalanceInSmsPackage")) {
            reason = Reason.INSUFFICIENT_BALANCE;
        } else {
            reason = Reason.UNKNOWN;
        }
        return new SmsException(reason, reason == Reason.UNKNOWN ? code + " " + message : null);
    }

    private static String normalizePhone(String phone) {
        if (phone.startsWith("+")) return phone;
        if (phone.startsWith("86") && phone.length() == 13) return "+" + phone;
        return "+86" + phone;
    }

    private static String sha256Hex(String data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(data.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] hmacSha256(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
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
