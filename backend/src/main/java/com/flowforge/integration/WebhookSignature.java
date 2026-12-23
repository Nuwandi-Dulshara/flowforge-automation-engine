package com.flowforge.integration;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class WebhookSignature {
    private WebhookSignature() {}

    static String sign(byte[] secret, String key, String method, String event, String timestamp, byte[] body) {
        return "sha256=" + HexFormat.of().formatHex(digest(secret, key, method, event, timestamp, body));
    }

    static boolean verify(byte[] secret, String key, String method, String event, String timestamp, byte[] body, String signature) {
        if (signature == null || !signature.matches("sha256=[0-9a-fA-F]{64}")) return false;
        return MessageDigest.isEqual(digest(secret, key, method, event, timestamp, body),
                HexFormat.of().parseHex(signature.substring(7)));
    }

    private static byte[] digest(byte[] secret, String key, String method, String event, String timestamp, byte[] body) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update((timestamp + "\n" + key + "\n" + method + "\n" + event + "\n").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(body);
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("Webhook signature computation is unavailable.");
        }
    }

    static byte[] secret(String value) {
        if (value.length() < 32 || value.length() > 512
                || value.chars().anyMatch(character -> character < 33 || character > 126)) {
            throw com.flowforge.workspace.Workspaces.bad("A webhook credential requires a 32 to 512 character printable secret.");
        }
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
