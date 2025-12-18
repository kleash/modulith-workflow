package com.modulith.workflow.storage;

import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class StorageService {

    private static final Logger log = LoggerFactory.getLogger(StorageService.class);
    private final StorageProperties properties;
    private MinioClient client;
    private boolean localFallback = false;

    @PostConstruct
    public void init() throws Exception {
        try {
            client = MinioClient.builder()
                    .endpoint(properties.getEndpoint())
                    .credentials(properties.getAccessKey(), properties.getSecretKey())
                    .build();
            boolean exists = client.bucketExists(BucketExistsArgs.builder().bucket(properties.getBucket()).build());
            if (!exists) {
                client.makeBucket(MakeBucketArgs.builder().bucket(properties.getBucket()).build());
            }
            log.info("MinIO client initialized against {}", properties.getEndpoint());
        } catch (Exception e) {
            log.warn("MinIO not reachable, falling back to local storage: {}", e.getMessage());
            localFallback = true;
        }
    }

    public String store(Path path, String key) {
        if (localFallback) {
            return storeLocally(path, key);
        }
        try (InputStream in = Files.newInputStream(path)) {
            client.putObject(PutObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(key)
                    .stream(in, Files.size(path), -1)
                    .build());
            log.info("Stored object key={} size={}", key, Files.size(path));
            return key;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to store object to MinIO", e);
        }
    }

    public String storeBytes(byte[] data, String key) {
        if (localFallback) {
            try {
                Path path = Path.of("data/local-storage", key);
                Files.createDirectories(path.getParent());
                Files.write(path, data);
                return path.toString();
            } catch (Exception e) {
                throw new IllegalStateException("Failed to store object locally", e);
            }
        }
        try (InputStream in = new ByteArrayInputStream(data)) {
            client.putObject(PutObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(key)
                    .stream(in, data.length, -1)
                    .build());
            log.info("Stored bytes key={} size={}", key, data.length);
            return key;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to store object to MinIO", e);
        }
    }

    public String buildKey(String prefix, String fileName) {
        return prefix + "/" + Instant.now().toEpochMilli() + "-" + fileName;
    }

    public byte[] read(String location) {
        if (location == null || location.isBlank()) {
            throw new IllegalArgumentException("Storage location is required");
        }
        if (localFallback) {
            Path path = resolveLocalPath(location);
            try {
                return Files.readAllBytes(path);
            } catch (Exception e) {
                throw new IllegalStateException("Failed to read local object " + path, e);
            }
        }
        try (InputStream in = client.getObject(GetObjectArgs.builder()
                .bucket(properties.getBucket())
                .object(location)
                .build())) {
            return in.readAllBytes();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to read object from MinIO", e);
        }
    }

    private String storeLocally(Path path, String key) {
        try {
            Path target = Path.of("data/local-storage", key);
            Files.createDirectories(target.getParent());
            Files.copy(path, target);
            log.info("Stored file locally at {}", target);
            return target.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to store file locally", e);
        }
    }

    private Path resolveLocalPath(String location) {
        Path direct = Path.of(location);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fallback = Path.of("data/local-storage", location);
        if (Files.exists(fallback)) {
            return fallback;
        }
        throw new IllegalStateException("No local artifact for " + location);
    }
}
