package com.hitorro.dms.api;

import com.hitorro.basedms.search.SearchIndex;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SearchApiReindexTest extends RenditionApiTestBase {
    @Test
    void reindexIsForbiddenForNonAdminsAndUnauthorizedAnonymously() throws Exception {
        mvc.perform(post("/api/v1/admin/search/reindex").header("Authorization", bearer(fixture.aliceToken))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/search/reindex")).andExpect(status().isUnauthorized());
    }

    @Test
    void adminReindexReturnsTheCountAndSearchWorksAfterIt() throws Exception {
        String w = "zq" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String guid = document(fixture.aliceToken, "Reindexed " + w);
        mvc.perform(multipart("/api/v1/objects/" + guid + "/contents").part(part("file", "r.txt", "text/plain", "body " + w))
                .header("Authorization", bearer(fixture.aliceToken))).andExpect(status().isCreated());
        SearchIndex.configure(null);   // the index loses everything
        JsonNode lost = json(mvc.perform(get("/api/v1/search?q=" + w).header("Authorization", bearer(fixture.aliceToken))).andExpect(status().isOk()).andReturn());
        assertEquals(0, lost.get("total").asInt());

        MvcResult r = mvc.perform(post("/api/v1/admin/search/reindex").header("Authorization", bearer(fixture.adminToken))).andExpect(status().isOk()).andReturn();
        assertTrue(json(r).get("indexed").asInt() >= 1);
        JsonNode found = json(mvc.perform(get("/api/v1/search?q=" + w).header("Authorization", bearer(fixture.aliceToken))).andExpect(status().isOk()).andReturn());
        assertEquals(1, found.get("total").asInt());
        assertEquals(guid, found.get("items").get(0).get("object").get("guid").asString());
        assertTrue(found.get("items").get(0).get("snippet").asString().contains("<mark>" + w + "</mark>"));
    }
}
