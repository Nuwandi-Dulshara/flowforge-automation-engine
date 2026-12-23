package com.flowforge.common;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
class SqlServerAcceptanceTest {
    @Test
    @EnabledIfEnvironmentVariable(named = "TEST_FRESH_DB_URL",
            matches = "(?i).*;databaseName=FlowForge_(?:(?:Phase3|Phase4B|Phase5)_Fresh|Phase6_Fresh(?:_[a-z0-9]+)?)(?:;.*)?")
    void migratesFreshSqlServerDatabase() {
        var url = System.getenv("TEST_FRESH_DB_URL");
        var flyway = Flyway.configure().dataSource(url, System.getenv("TEST_DB_USERNAME"),
                System.getenv("TEST_DB_PASSWORD")).cleanDisabled(true).load();
        flyway.migrate();
        flyway.validate();
        assertEquals("39", flyway.info().current().getVersion().getVersion());
        assertEquals(0, flyway.migrate().migrationsExecuted);
    }

    @Test
    void migratesAndRejectsDuplicateNormalizedEmail() throws SQLException {
        var url = System.getenv("TEST_DB_URL");
        var username = System.getenv("TEST_DB_USERNAME");
        var password = System.getenv("TEST_DB_PASSWORD");
        assertTrue(url.matches("(?i).*;databaseName=FlowForge_Test(?:;.*)?"),
                "Use the isolated FlowForge_Test database");
        var flyway = Flyway.configure().dataSource(url, username, password).cleanDisabled(true).load();
        flyway.migrate();
        flyway.validate();
        assertEquals(0, flyway.migrate().migrationsExecuted);
        try (var connection = DriverManager.getConnection(url, username, password)) {
            connection.setAutoCommit(false);
            try (var insert = connection.prepareStatement("""
                    INSERT INTO users (id, email, normalized_email, password_hash, display_name, status)
                    VALUES (?, ?, ?, 'test-placeholder', 'Acceptance test', 'PENDING')
                    """)) {
                var email = UUID.randomUUID() + "@example.test";
                insert.setString(1, UUID.randomUUID().toString());
                insert.setString(2, email);
                insert.setString(3, email);
                assertEquals(1, insert.executeUpdate());
                insert.setString(1, UUID.randomUUID().toString());
                var conflict = assertThrows(SQLException.class, insert::executeUpdate);
                assertTrue(conflict.getErrorCode() == 2627 || conflict.getErrorCode() == 2601);
            } finally {
                connection.rollback();
            }
        }
    }
}
