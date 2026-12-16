package com.hitorro.dms.api;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** HITORRO-92: GET/POST/DELETE /api/v1/contents/{id}/renditions. */
class RenditionManagementApiTest extends RenditionApiTestBase {
    private String alice() {
        return bearer(fixture.aliceToken);
    }

    private JsonNode list(long id, String auth) throws Exception {
        return json(mvc.perform(get("/api/v1/contents/" + id + "/renditions").header("Authorization", auth)).andExpect(status().isOk()).andReturn());
    }

    private static JsonNode entry(JsonNode list, String format) {
        for (JsonNode n : list) {
            if (format.equals(n.get("format").asString())) {
                return n;
            }
        }
        return null;
    }

    private void attach(long id, String format, String text, int expected) throws Exception {
        mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/contents/" + id + "/renditions").part(part("file", "made." + format, "application/octet-stream", text))
                .part(part("format", null, "text/plain", format)).header("Authorization", alice())).andExpect(status().is(expected));
    }

    @Test
    void listShowsPrimaryAttachedTransformedPendingAndFailed() throws Exception {
        long id = uploadedText(fixture.aliceToken);
        attach(id, "png", "attached-bytes", 201);
        mvc.perform(get("/api/v1/contents/" + id + "/renditions/html").header("Authorization", alice())).andExpect(status().isAccepted());
        mvc.perform(get("/api/v1/contents/" + id + "/renditions/csv").header("Authorization", alice())).andExpect(status().isUnprocessableContent());
        MvcResult pending = mvc.perform(get("/api/v1/contents/" + id + "/renditions").header("Authorization", alice())).andExpect(status().isOk()).andReturn();
        JsonNode l = json(pending);
        JsonNode primary = l.get(0);
        assertTrue(primary.get("primary").asBoolean());
        assertEquals("uploaded", primary.get("origin").asString());
        assertEquals("txt", primary.get("format").asString());
        assertEquals("text/plain", primary.get("mimeType").asString());
        assertEquals(5, primary.get("size").asLong());
        assertFalse(primary.get("created").isNull());
        assertEquals(id, primary.get("contentId").asLong());
        JsonNode png = entry(l, "png");
        assertFalse(png.get("primary").asBoolean());
        assertEquals("uploaded", png.get("origin").asString());
        assertEquals("ready", png.get("status").asString());
        assertEquals(14, png.get("size").asLong());
        JsonNode html = entry(l, "html");
        assertEquals("transformed", html.get("origin").asString());
        assertEquals("pending", html.get("status").asString());
        JsonNode csv = entry(l, "csv");
        assertEquals("failed", csv.get("status").asString());
        assertEquals("no_conversion", csv.get("reason").asString());
        assertFalse(pending.getResponse().getContentAsString().contains("is configured"), "no converter text");
        runQueue();
        assertEquals("ready", entry(list(id, alice()), "html").get("status").asString());
    }

    @Test
    void attachStoresTheFileAndItIsServedLikeAnyRendition() throws Exception {
        long id = uploadedText(fixture.aliceToken);
        MvcResult r = mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/contents/" + id + "/renditions").part(part("file", "mine.pdf", "application/pdf", "%PDF-mine"))
                .param("format", "pdf").header("Authorization", alice())).andExpect(status().isCreated()).andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.origin").value("uploaded")).andExpect(jsonPath("$.primary").value(false)).andReturn();
        assertTrue(r.getResponse().getHeader("Location").endsWith("/renditions/pdf"));
        assertNotNull(entry(list(id, alice()), "pdf"));
        queued.clear();
        mvc.perform(get("/api/v1/contents/" + id + "/renditions/pdf").header("Authorization", alice())).andExpect(status().isOk()).andExpect(content().string("%PDF-mine"));
        assertTrue(queued.isEmpty(), "an attached file is not regenerated");
    }

    @Test
    void attachValidatesFormatFilePartAndDuplicates() throws Exception {
        long id = uploadedText(fixture.aliceToken);
        mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/contents/" + id + "/renditions").part(part("file", "x.bin", "application/octet-stream", "x"))
                .param("format", "no-such-format").header("Authorization", alice())).andExpect(status().isBadRequest());
        mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/contents/" + id + "/renditions").param("format", "pdf").header("Authorization", alice()))
                .andExpect(status().isBadRequest());
        mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/contents/" + id + "/renditions").part(part("file", "x.bin", "application/octet-stream", "x"))
                .header("Authorization", alice())).andExpect(status().isBadRequest());
        mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/contents/" + id + "/renditions").part(part("file", "x.bin", "application/octet-stream", "x"))
                .param("format", "pdf").param("modifier", "no good!").header("Authorization", alice())).andExpect(status().isBadRequest());
        attach(id, "pdf", "one", 201);
        attach(id, "pdf", "two", 409);
        attach(id, "txt", "the primary's own format", 409);
    }

    @Test
    void deleteRemovesAnAttachedAndAGeneratedRendition() throws Exception {
        long id = uploadedText(fixture.aliceToken);
        attach(id, "pdf", "mine", 201);
        mvc.perform(get("/api/v1/contents/" + id + "/renditions/html").header("Authorization", alice())).andExpect(status().isAccepted());
        runQueue();
        assertNotNull(entry(list(id, alice()), "html"));
        mvc.perform(delete("/api/v1/contents/" + id + "/renditions/pdf").header("Authorization", alice())).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/contents/" + id + "/renditions/html").header("Authorization", alice())).andExpect(status().isNoContent());
        JsonNode l = list(id, alice());
        assertNull(entry(l, "pdf"));
        assertNull(entry(l, "html"));
        assertEquals(1, l.size());
        queued.clear();
        mvc.perform(delete("/api/v1/contents/" + id + "/renditions/pdf").header("Authorization", alice())).andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/contents/" + id + "/renditions/no-such-format").header("Authorization", alice())).andExpect(status().isNotFound());
        assertTrue(queued.isEmpty(), "deleting queues nothing");
    }

    @Test
    void thePrimaryCannotBeDeleted() throws Exception {
        long id = uploadedText(fixture.aliceToken);
        mvc.perform(delete("/api/v1/contents/" + id + "/renditions/txt").header("Authorization", alice())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("primary_rendition"));
        mvc.perform(delete("/api/v1/contents/" + id + "/renditions/txt").header("Authorization", bearer(fixture.adminToken))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/contents/" + id).header("Authorization", alice())).andExpect(status().isOk()).andExpect(content().string("hello"));
        assertTrue(list(id, alice()).get(0).get("primary").asBoolean());
    }

    @Test
    void acl() throws Exception {
        String guid = document(fixture.aliceToken, "acl");
        long id = uploadedText(fixture.aliceToken, guid);
        attach(id, "pdf", "mine", 201);
        // no token
        mvc.perform(get("/api/v1/contents/" + id + "/renditions")).andExpect(status().isUnauthorized());
        mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/contents/" + id + "/renditions").part(part("file", "x", "text/plain", "x")).param("format", "png"))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/v1/contents/" + id + "/renditions/pdf")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/contents/" + id + "/renditions/html:transform")).andExpect(status().isUnauthorized());
        // another realm: the file does not exist for bob
        String bob = bearer(fixture.bobToken);
        mvc.perform(get("/api/v1/contents/" + id + "/renditions").header("Authorization", bob)).andExpect(status().isNotFound());
        mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/contents/" + id + "/renditions").part(part("file", "x", "text/plain", "x")).param("format", "png")
                .header("Authorization", bob)).andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/contents/" + id + "/renditions/pdf").header("Authorization", bob)).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/contents/" + id + "/renditions/html:transform").header("Authorization", bob)).andExpect(status().isNotFound());
        // unknown file
        mvc.perform(get("/api/v1/contents/987654321/renditions").header("Authorization", alice())).andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/contents/987654321/renditions/pdf").header("Authorization", alice())).andExpect(status().isNotFound());
        // read only: may list, may not attach or delete
        makeReadOnly(guid);
        assertNotNull(entry(list(id, alice()), "pdf"));
        mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/contents/" + id + "/renditions").part(part("file", "x", "text/plain", "x")).param("format", "png")
                .header("Authorization", alice())).andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/contents/" + id + "/renditions/pdf").header("Authorization", alice())).andExpect(status().isForbidden());
        assertNotNull(entry(list(id, alice()), "pdf"), "still there");
    }

    private org.springframework.test.web.servlet.ResultActions replace(long id, String auth, String text) throws Exception {
        var b = MockMvcRequestBuilders.multipart(org.springframework.http.HttpMethod.PUT, "/api/v1/contents/" + id + "/primary");
        if (text != null) {
            b.part(part("file", "new.txt", "text/plain", text));
        }
        if (auth != null) {
            b.header("Authorization", auth);
        }
        return mvc.perform(b);
    }

    /** HITORRO-98: PUT /api/v1/contents/{id}/primary. */
    @Test
    void replacePrimaryChangesTheBytesInPlace() throws Exception {
        String guid = document(fixture.aliceToken, "replace");
        long id = uploadedText(fixture.aliceToken, guid);
        replace(id, alice(), "a much longer text").andExpect(status().isOk())
                .andExpect(jsonPath("$.primary").value(true)).andExpect(jsonPath("$.contentId").value(id)).andExpect(jsonPath("$.size").value(18));
        mvc.perform(get("/api/v1/contents/" + id).header("Authorization", alice())).andExpect(status().isOk()).andExpect(content().string("a much longer text"));
        assertEquals(18, list(id, alice()).get(0).get("size").asLong());
    }

    @Test
    void replacePrimaryIsRefusedWithoutWriteAnonymousUnknownOrWithoutFile() throws Exception {
        String guid = document(fixture.aliceToken, "replace-acl");
        long id = uploadedText(fixture.aliceToken, guid);
        replace(id, null, "x").andExpect(status().isUnauthorized());
        replace(id, bearer(fixture.bobToken), "x").andExpect(status().isNotFound());
        replace(987654321L, alice(), "x").andExpect(status().isNotFound());
        replace(id, alice(), null).andExpect(status().isBadRequest());
        makeReadOnly(guid);
        replace(id, alice(), "x").andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/contents/" + id).header("Authorization", alice())).andExpect(content().string("hello"));
    }

    @Test
    void replacePrimaryIsRefusedWhileSomebodyElseHasItCheckedOut() throws Exception {
        String guid = document(fixture.aliceToken, "replace-lock");
        long id = uploadedText(fixture.aliceToken, guid);
        mvc.perform(post("/api/v1/objects/" + guid + "/versions/checkout").header("Authorization", bearer(fixture.adminToken))).andExpect(status().isOk());
        replace(id, alice(), "x").andExpect(status().isConflict());
        mvc.perform(get("/api/v1/contents/" + id).header("Authorization", alice())).andExpect(content().string("hello"));
    }
}
