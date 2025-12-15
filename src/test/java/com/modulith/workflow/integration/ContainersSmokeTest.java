package com.modulith.workflow.integration;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
@org.junit.jupiter.api.Disabled("Requires Docker daemon and network to pull images")
class ContainersSmokeTest {

    @Container
    static MariaDBContainer<?> mariadb = new MariaDBContainer<>("mariadb:11.2");

    @Container
    static KafkaContainer kafka = new KafkaContainer("confluentinc/cp-kafka:7.5.0");

    @Container
    static GenericContainer<?> minio = new GenericContainer<>("minio/minio")
            .withEnv("MINIO_ACCESS_KEY", "minioadmin")
            .withEnv("MINIO_SECRET_KEY", "minioadmin")
            .withCommand("server /data")
            .withExposedPorts(9000);

    @Container
    static GenericContainer<?> sftp = new GenericContainer<>("atmoz/sftp:latest")
            .withEnv("SFTP_USERS", "demo:demo:1001")
            .withExposedPorts(22);

    @Test
    void containersShouldStart() {
        assertThat(mariadb.isRunning()).isTrue();
        assertThat(kafka.isRunning()).isTrue();
        assertThat(minio.isRunning()).isTrue();
        assertThat(sftp.isRunning()).isTrue();
    }
}
