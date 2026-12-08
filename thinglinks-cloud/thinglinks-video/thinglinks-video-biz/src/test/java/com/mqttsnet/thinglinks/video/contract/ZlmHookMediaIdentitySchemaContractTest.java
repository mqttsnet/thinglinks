package com.mqttsnet.thinglinks.video.contract;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ZlmHookMediaIdentitySchemaContractTest {

    @Test
    void newTenantSchemasShareTheMediaIdentityUniqueConstraint() throws IOException {
        Path root = repositoryRoot();
        String mysql = Files.readString(root.resolve(
                "thinglinks-public/thinglinks-tenant-datasource-init/src/main/resources/"
                        + "schema/mysql/thinglinks_base.sql"));
        String dm = Files.readString(root.resolve(
                "thinglinks-public/thinglinks-tenant-datasource-init/src/main/resources/"
                        + "schema/dm/thinglinks_base.sql"));

        assertTrue(mysql.contains(
                "UNIQUE KEY `uk_media_identification` (`media_identification`)"));
        assertTrue(dm.contains(
                "CONSTRAINT \"uk_media_identification\" "
                        + "UNIQUE(\"media_identification\")"));
    }

    @Test
    void existingMysqlTenantsUseVersionedMigration() throws IOException {
        Path root = repositoryRoot();
        String migration = Files.readString(root.resolve(
                "docs/db/mysql/tenant/migration/V1.5.0__apply_schema.sql"));
        assertTrue(migration.contains(
                "ALTER TABLE `video_media_server`\n"
                        + "ADD UNIQUE KEY `uk_media_identification` (`media_identification`);"));
    }

    private static Path repositoryRoot() {
        Path current = Path.of("").toAbsolutePath();
        while (current != null) {
            if (Files.isDirectory(current.resolve("thinglinks-video"))
                    && Files.isDirectory(current.resolve("thinglinks-public"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("repository root not found");
    }
}
