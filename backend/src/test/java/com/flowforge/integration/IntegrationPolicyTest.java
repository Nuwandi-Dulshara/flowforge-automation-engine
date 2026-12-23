package com.flowforge.integration;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IntegrationPolicyTest {
    @Test
    void rejectsNonPublicConnectionDestinations() throws Exception {
        for (var host : new String[]{"127.0.0.1", "10.0.0.1", "172.16.0.1", "192.168.0.1",
                "169.254.169.254", "100.64.0.1", "::1", "::ffff:127.0.0.1", "fe80::1", "fd00::1"}) {
            assertThrows(UnknownHostException.class, () -> OutboundDns.requirePublic(InetAddress.getByName(host)), host);
        }
        OutboundDns.requirePublic(InetAddress.getByName("8.8.8.8"));
        OutboundDns.requirePublic(InetAddress.getByName("2001:4860:4860::8888"));
    }

    @Test
    void webhookSignatureBindsRawBodyEventMethodAndEndpoint() {
        var secret = WebhookSignature.secret("phase-five-unit-test-webhook-key-0000");
        byte[] body = "{\"amount\":12}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var key = "whk_example";
        var event = "event-1";
        var time = "1797849000";
        var signature = WebhookSignature.sign(secret, key, "POST", event, time, body);
        assertTrue(WebhookSignature.verify(secret, key, "POST", event, time, body, signature));
        assertFalse(WebhookSignature.verify(secret, key, "PUT", event, time, body, signature));
        assertFalse(WebhookSignature.verify(secret, "whk_other", "POST", event, time, body, signature));
        assertFalse(WebhookSignature.verify(secret, key, "POST", "event-2", time, body, signature));
        assertFalse(WebhookSignature.verify(secret, key, "POST", event, time, new byte[0], signature));
    }

    @Test
    void computesCronInConfiguredTimeZoneAndSkipsElapsedIntervals() {
        var start = Instant.parse("2026-12-21T00:00:00Z");
        var cron = new IntegrationSchedules.Timing(IntegrationSchedules.Type.CRON, "0 0 8 * * *", null, "Asia/Colombo", start);
        assertEquals(Instant.parse("2026-12-21T02:30:00Z"), IntegrationSchedules.next(cron, start));
        var interval = new IntegrationSchedules.Timing(IntegrationSchedules.Type.INTERVAL, null, 60, "UTC", start);
        assertEquals(start.plusSeconds(180), IntegrationSchedules.next(interval, start.plusSeconds(150)));
    }
}
