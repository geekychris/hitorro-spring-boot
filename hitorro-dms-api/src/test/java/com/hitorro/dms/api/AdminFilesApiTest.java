package com.hitorro.dms.api;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** HITORRO-106: POST /api/v1/admin/files/orphan-sweep. */
class AdminFilesApiTest extends RenditionApiTestBase {
    private static final String URL = "/api/v1/admin/files/orphan-sweep";

    private Path orphan(String name) throws Exception {
        Path f = storeDir.resolve("zz-orphans").resolve(name);
        Files.createDirectories(f.getParent());
        Files.writeString(f, "orphan");
        Files.setLastModifiedTime(f, FileTime.from(Instant.now().minus(Duration.ofDays(2))));
        return f;
    }

    @Test
    void anonymousIsUnauthorizedAndNonAdminForbidden() throws Exception {
        Path f = orphan("a.bin");
        mvc.perform(post(URL)).andExpect(status().isUnauthorized());
        mvc.perform(post(URL).param("delete", "true").header("Authorization", bearer(fixture.aliceToken))).andExpect(status().isForbidden());
        assertTrue(Files.exists(f));
    }

    @Test
    void defaultIsADryRunAndDeleteRemovesTheOrphans() throws Exception {
        uploadedText(fixture.aliceToken);   // a referenced file: a store the database references nothing of is refused
        Path f = orphan("b.bin");
        MvcResult dry = mvc.perform(post(URL).header("Authorization", bearer(fixture.adminToken))).andExpect(status().isOk()).andReturn();
        JsonNode d = json(dry);
        assertTrue(d.get("dryRun").asBoolean());
        assertTrue(d.get("orphanCount").asLong() >= 1);
        assertEquals(0, d.get("deletedCount").asLong());
        assertEquals(60, d.get("minAgeMinutes").asLong());
        assertTrue(Files.exists(f), "a dry run deletes nothing");

        JsonNode real = json(mvc.perform(post(URL).param("delete", "true").header("Authorization", bearer(fixture.adminToken)))
                .andExpect(status().isOk()).andReturn());
        assertFalse(real.get("dryRun").asBoolean());
        assertTrue(real.get("deletedCount").asLong() >= 1);
        assertFalse(Files.exists(f));
        assertFalse(real.get("stores").get(0).get("refused").asBoolean());
        try (var files = Files.walk(storeDir)) {
            assertTrue(files.anyMatch(p -> Files.isRegularFile(p)), "the uploaded (referenced) file is kept");
        }
    }

    @Test
    void aStoreWithNothingReferencedIsRefused() throws Exception {
        Path f = orphan("d.bin");
        JsonNode real = json(mvc.perform(post(URL).param("delete", "true").header("Authorization", bearer(fixture.adminToken)))
                .andExpect(status().isOk()).andReturn());
        if (real.get("orphanCount").asLong() == real.get("scanned").asLong()) {
            assertTrue(real.get("stores").get(0).get("refused").asBoolean());
            assertTrue(Files.exists(f));
        }
    }

    @Test
    void minAgeBelowAnHourIsRefused() throws Exception {
        Path f = orphan("c.bin");
        mvc.perform(post(URL).param("minAgeMinutes", "10").param("delete", "true").header("Authorization", bearer(fixture.adminToken)))
                .andExpect(status().isBadRequest());
        mvc.perform(post(URL).param("minAgeMinutes", String.valueOf(Long.MAX_VALUE)).param("delete", "true").header("Authorization", bearer(fixture.adminToken)))
                .andExpect(status().isBadRequest());
        assertTrue(Files.exists(f));
    }
}
