package com.flowforge.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowforge.security.SecretEncryption;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SecurityMail {
    private final JdbcTemplate database;
    private final JavaMailSender smtp;
    private final ObjectMapper json;
    private final SecretEncryption encryption;
    private final String from;

    public SecurityMail(JdbcTemplate database, JavaMailSender smtp, ObjectMapper json, SecretEncryption encryption,
                        @Value("${MAIL_FROM:no-reply@flowforge.test}") String from) {
        this.database = database;
        this.smtp = smtp;
        this.json = json;
        this.encryption = encryption;
        this.from = from;
    }

    public void queue(String to, String subject, String text, int minutes) {
        var id = UUID.randomUUID().toString();
        try {
            var payload = encryption.encrypt(json.writeValueAsBytes(new Message(to, subject, text)), context(id));
            database.update("""
                    INSERT INTO security_mail_outbox (id, payload, expires_at)
                    VALUES (?, ?, DATEADD(minute, ?, SYSUTCDATETIME()))
                    """, id, payload, minutes);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Mail could not be queued", error);
        }
    }

    @Transactional
    @Scheduled(fixedDelayString = "${FLOWFORGE_MAIL_POLL_MS:5000}", initialDelayString = "${FLOWFORGE_MAIL_POLL_MS:5000}")
    public void deliver() {
        database.update("DELETE FROM security_mail_outbox WHERE expires_at <= SYSUTCDATETIME()");
        database.query("""
                SELECT TOP (10) id, payload, attempts FROM security_mail_outbox WITH (UPDLOCK, READPAST, ROWLOCK)
                WHERE next_attempt_at <= SYSUTCDATETIME() AND expires_at > SYSUTCDATETIME()
                ORDER BY next_attempt_at
                """, (row, index) -> new Pending(row.getString(1), row.getBytes(2), row.getInt(3)))
                .forEach(this::deliverOne);
    }

    private void deliverOne(Pending pending) {
        try {
            var payload = json.readValue(encryption.decrypt(pending.payload(), context(pending.id())), Message.class);
            var message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(payload.to());
            message.setSubject(payload.subject());
            message.setText(payload.text());
            smtp.send(message);
            database.update("DELETE FROM security_mail_outbox WHERE id = ?", pending.id());
        } catch (IOException | RuntimeException failure) {
            var delay = Math.min(30, 1 << Math.min(pending.attempts(), 5));
            database.update("""
                    UPDATE security_mail_outbox SET attempts = attempts + 1,
                       next_attempt_at = DATEADD(minute, ?, SYSUTCDATETIME()) WHERE id = ?
                    """, delay, pending.id());
            LoggerFactory.getLogger(SecurityMail.class).warn("Security email delivery failed for job {} with {}",
                    pending.id(), failure.getClass().getSimpleName());
        }
    }

    private byte[] context(String id) {
        return ("mail:" + UUID.fromString(id)).getBytes(StandardCharsets.UTF_8);
    }

    private record Pending(String id, byte[] payload, int attempts) {}
    private record Message(String to, String subject, String text) {}
}
