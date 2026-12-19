package com.flowforge.contact;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ContactRepository {
    private final JdbcTemplate database;

    public ContactRepository(JdbcTemplate database) {
        this.database = database;
    }

    public void insert(UUID id, ContactRequest message) {
        database.update("""
                INSERT INTO contact_messages (id, name, email, subject, message)
                VALUES (?, ?, ?, ?, ?)
                """, id.toString(), message.name().strip(), message.email().strip(),
                message.subject().strip(), message.message().strip());
    }
}
