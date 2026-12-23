package com.flowforge.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.flowforge.common.ApiFailure;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

@Service
public class IntegrationMail {
    private final JavaMailSender defaultSender;
    private final IntegrationCredentials credentials;
    private final String from;

    IntegrationMail(JavaMailSender defaultSender, IntegrationCredentials credentials,
            @Value("${MAIL_FROM:no-reply@flowforge.test}") String from) {
        this.defaultSender = defaultSender;
        this.credentials = credentials;
        this.from = from;
    }

    public JsonNode send(UUID workspace, UUID actor, JsonNode config, BooleanSupplier active) {
        var recipients = addresses(config.path("recipient").asText());
        var cc = addresses(config.path("cc").asText());
        var bcc = addresses(config.path("bcc").asText());
        var subject = config.path("subject").asText();
        var body = config.path("body").asText();
        var type = config.path("contentType").asText("text/plain");
        if (recipients.length == 0 || recipients.length + cc.length + bcc.length > 10
                || subject.isBlank() || subject.length() > 240 || subject.chars().anyMatch(value -> value < 32)
                || body.length() > 32_768 || !List.of("text/plain", "text/html").contains(type)) {
            throw invalid("Invalid email message.");
        }
        var attachments = attachments(config.path("attachments"));
        var sender = sender(workspace, actor, config.path("credentialRef").asText());
        try {
            var mime = sender.createMimeMessage();
            var message = new MimeMessageHelper(mime, !attachments.isEmpty(), StandardCharsets.UTF_8.name());
            message.setFrom(from);
            message.setTo(recipients);
            if (cc.length > 0) message.setCc(cc);
            if (bcc.length > 0) message.setBcc(bcc);
            message.setSubject(subject);
            message.setText(body, "text/html".equals(type));
            for (var attachment : attachments) {
                message.addAttachment(attachment.name(), new ByteArrayResource(attachment.content()), attachment.type());
            }
            if (!active.getAsBoolean()) throw new ApiFailure(HttpStatus.CONFLICT, "SMTP_CANCELLED", "Mail was cancelled.");
            sender.send(mime);
            return JsonNodeFactory.instance.objectNode().put("status", "ACCEPTED_BY_SMTP")
                    .put("recipientCount", recipients.length + cc.length + bcc.length).put("attachmentCount", attachments.size());
        } catch (MailException failure) {
            throw new ApiFailure(HttpStatus.BAD_GATEWAY, "SMTP_DELIVERY_FAILED", "The configured SMTP relay did not confirm receipt.");
        } catch (MessagingException malformed) {
            throw invalid("The email message could not be constructed.");
        }
    }

    private JavaMailSender sender(UUID workspace, UUID actor, String reference) {
        if (reference.isBlank()) return defaultSender;
        if (!(defaultSender instanceof JavaMailSenderImpl configured)) throw invalid("The SMTP relay does not support custom credentials.");
        UUID id;
        try {
            id = UUID.fromString(reference);
        } catch (IllegalArgumentException malformed) {
            throw invalid("Invalid SMTP credential reference.");
        }
        var secret = credentials.resolve(workspace, actor, id, IntegrationCredentials.Type.SMTP);
        var username = secret.path("username").asText();
        var password = secret.path("password").asText();
        if (username.isBlank() || password.isBlank()) throw invalid("The SMTP credential is incomplete.");
        var sender = new JavaMailSenderImpl();
        sender.setHost(configured.getHost());
        sender.setPort(configured.getPort());
        sender.setProtocol(configured.getProtocol());
        var properties = new Properties();
        properties.putAll(configured.getJavaMailProperties());
        properties.put("mail.smtp.auth", "true");
        properties.put("mail.smtp.starttls.enable", "true");
        properties.put("mail.smtp.starttls.required", "true");
        properties.put("mail.smtp.ssl.checkserveridentity", "true");
        sender.setJavaMailProperties(properties);
        sender.setUsername(username);
        sender.setPassword(password);
        return sender;
    }

    private InternetAddress[] addresses(String value) {
        if (value.isBlank()) return new InternetAddress[0];
        if (value.length() > 2048 || value.chars().anyMatch(character -> character < 32)) throw invalid("Invalid email address.");
        try {
            var addresses = InternetAddress.parse(value, true);
            for (var address : addresses) {
                if (address.isGroup()) throw invalid("Email address groups are unavailable.");
                address.validate();
            }
            return addresses;
        } catch (MessagingException malformed) {
            throw invalid("Invalid email address.");
        }
    }

    private List<Attachment> attachments(JsonNode configured) {
        if (configured.isMissingNode() || configured.isNull()) return List.of();
        if (!configured.isArray() || configured.size() > 4) throw invalid("Use up to four email attachments.");
        var attachments = new ArrayList<Attachment>();
        int size = 0;
        for (var item : configured) {
            var name = item.path("name").asText();
            var value = item.path("content");
            var type = item.path("contentType").asText("text/plain");
            if (!name.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,79}") || !value.isTextual()
                    || !List.of("text/plain", "text/csv", "application/json").contains(type)) {
                throw invalid("Invalid attachment name, content or media type.");
            }
            var bytes = value.textValue().getBytes(StandardCharsets.UTF_8);
            size += bytes.length;
            if (size > 65_536) throw invalid("Email attachments exceed the combined size limit.");
            attachments.add(new Attachment(name, type, bytes));
        }
        return attachments;
    }

    private ApiFailure invalid(String message) {
        return new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_EMAIL_CONFIGURATION", message);
    }

    private record Attachment(String name, String type, byte[] content) {}
}
