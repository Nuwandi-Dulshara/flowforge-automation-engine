package com.flowforge.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@EnabledIfEnvironmentVariable(named = "PHASE5_MAILPIT_SMTP_PORT", matches = "[0-9]+")
class IntegrationMailAcceptanceTest {
    @Test
    void sendsHtmlEmailAndCsvAttachmentToMailpit() throws Exception {
        var json = new ObjectMapper();
        var sender = new JavaMailSenderImpl();
        sender.setHost("127.0.0.1");
        sender.setPort(Integer.parseInt(System.getenv("PHASE5_MAILPIT_SMTP_PORT")));
        sender.getJavaMailProperties().setProperty("mail.smtp.connectiontimeout", "3000");
        sender.getJavaMailProperties().setProperty("mail.smtp.timeout", "3000");
        sender.getJavaMailProperties().setProperty("mail.smtp.writetimeout", "3000");
        var mail = new IntegrationMail(sender, mock(IntegrationCredentials.class), "workflow@example.test");
        var subject = "Phase 5 verification " + UUID.randomUUID();
        var config = json.createObjectNode().put("recipient", "recipient@example.test").put("subject", subject)
                .put("body", "<p>Report attached</p>").put("contentType", "text/html");
        config.putArray("attachments").addObject().put("name", "report.csv").put("content", "id,total\r\n1,90\r\n")
                .put("contentType", "text/csv");
        var receipt = mail.send(UUID.randomUUID(), UUID.randomUUID(), config, () -> true);
        assertEquals("ACCEPTED_BY_SMTP", receipt.path("status").asText());
        var base = System.getenv("PHASE5_MAILPIT_HTTP_URL");
        assertNotNull(base);
        try (var client = HttpClient.newHttpClient()) {
            var summary = client.send(HttpRequest.newBuilder(URI.create(base + "/api/v1/messages")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, summary.statusCode());
            var message = json.readTree(summary.body()).path("messages").findValues("Subject");
            assertTrue(message.stream().anyMatch(item -> subject.equals(item.asText())));
            var mailbox = json.readTree(summary.body()).path("messages");
            for (var item : mailbox) {
                if (!subject.equals(item.path("Subject").asText())) continue;
                var detail = client.send(HttpRequest.newBuilder(URI.create(base + "/api/v1/message/" + item.path("ID").asText())).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, detail.statusCode());
                var parsed = json.readTree(detail.body());
                assertTrue(parsed.path("HTML").asText().contains("Report attached"));
                assertEquals("report.csv", parsed.path("Attachments").get(0).path("FileName").asText());
            }
        }
    }
}
