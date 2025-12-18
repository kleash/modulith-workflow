package com.modulith.workflow.workflows;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.UUID;

@SpringBootTest
@Testcontainers
class FlywayMigrationIntegrationTest {

    @Container
    static final MariaDBContainer<?> mariaDb = new MariaDBContainer<>("mariadb:10.6");

    @DynamicPropertySource
    static void databaseProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mariaDb::getJdbcUrl);
        registry.add("spring.datasource.username", mariaDb::getUsername);
        registry.add("spring.datasource.password", mariaDb::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.mariadb.jdbc.Driver");
        registry.add("spring.flyway.enabled", () -> true);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void migrationsApplyAndTablesExist() {
        jdbcTemplate.execute("SELECT 1");
        String checksum = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO file_receipt(source_system, workflow, file_name, checksum, status, received_at, direction, correlation_id)
                VALUES (?,?,?,?,?,?,?,?)
                """,
                "TEST",
                "workflow1",
                "file.dat",
                checksum,
                "RECEIVED",
                Instant.now(),
                "INBOUND",
                UUID.randomUUID().toString());

        Integer attempt = jdbcTemplate.queryForObject("SELECT attempt FROM file_receipt WHERE checksum = ?", Integer.class, checksum);
        String stage = jdbcTemplate.queryForObject("SELECT stage FROM file_receipt WHERE checksum = ?", String.class, checksum);

        Assertions.assertThat(attempt).isEqualTo(1);
        Assertions.assertThat(stage).isEqualTo("RECEIVED");
        Assertions.assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM artifact_store_index", Long.class)).isEqualTo(0L);
        Assertions.assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM manual_action_audit", Long.class)).isEqualTo(0L);
        Assertions.assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM retry_job", Long.class)).isEqualTo(0L);
        Assertions.assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ack_override", Long.class)).isEqualTo(0L);
        Assertions.assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM repair_patch", Long.class)).isEqualTo(0L);
    }
}
