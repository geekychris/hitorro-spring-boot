package com.hitorro.dms.api;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** HITORRO-92: what can be made of a format, and asking for it. */
class TransformationsApiTest extends RenditionApiTestBase {
    private List<String> targets(String path, String token) throws Exception {
        JsonNode l = json(mvc.perform(get(path).header("Authorization", bearer(token))).andExpect(status().isOk()).andReturn());
        List<String> out = new ArrayList<>();
        for (JsonNode n : l) {
            out.add(n.get("targetFormat").asString());
        }
        return out;
    }

    @Test
    void byFormatComesFromTheRegistryAndTheConverters() throws Exception {
        assertEquals(List.of("html", "pdf", "png"), targets("/api/v1/formats/txt/transformations", fixture.aliceToken));
        JsonNode l = json(mvc.perform(get("/api/v1/formats/txt/transformations").header("Authorization", bearer(fixture.aliceToken))).andReturn());
        assertFalse(l.get(0).get("viaChain").asBoolean());
        assertTrue(l.get(2).get("viaChain").asBoolean());
        assertEquals(List.of("png"), targets("/api/v1/formats/pdf/transformations", fixture.aliceToken));
        installed.put("fake-pdf2png", false);
        assertEquals(List.of("html", "pdf"), targets("/api/v1/formats/txt/transformations", fixture.aliceToken));
        installed.put("fake-html2pdf", false);
        assertEquals(List.of("html"), targets("/api/v1/formats/txt/transformations", fixture.aliceToken));
        mvc.perform(get("/api/v1/formats/no-such-format/transformations").header("Authorization", bearer(fixture.aliceToken))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/formats/txt/transformations")).andExpect(status().isUnauthorized());
    }

    @Test
    void byContentEqualsTheFormatsAndEnforcesRead() throws Exception {
        long id = uploadedText(fixture.aliceToken);
        assertEquals(targets("/api/v1/formats/txt/transformations", fixture.aliceToken), targets("/api/v1/contents/" + id + "/transformations", fixture.aliceToken));
        mvc.perform(get("/api/v1/contents/" + id + "/transformations").header("Authorization", bearer(fixture.bobToken))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/contents/" + id + "/transformations")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/contents/987654321/transformations").header("Authorization", bearer(fixture.aliceToken))).andExpect(status().isNotFound());
    }

    @Test
    void transformIsAsyncAndTheResultShowsInTheList() throws Exception {
        long id = uploadedText(fixture.aliceToken);
        String alice = bearer(fixture.aliceToken);
        MvcResult r = mvc.perform(post("/api/v1/contents/" + id + "/renditions/html:transform").header("Authorization", alice))
                .andExpect(status().isAccepted()).andExpect(header().exists("Retry-After")).andExpect(jsonPath("$.status").value("pending")).andReturn();
        assertTrue(r.getResponse().getHeader("Location").endsWith("/api/v1/contents/" + id + "/renditions/html"), r.getResponse().getHeader("Location"));
        int first = queued.size();
        mvc.perform(post("/api/v1/contents/" + id + "/renditions/html:transform").header("Authorization", alice)).andExpect(status().isAccepted());
        assertEquals(first, queued.size(), "asked twice, queued once");
        JsonNode l = json(mvc.perform(get("/api/v1/contents/" + id + "/renditions").header("Authorization", alice)).andReturn());
        assertEquals("pending", l.get(1).get("status").asString());
        assertEquals("transformed", l.get(1).get("origin").asString());
        runQueue();
        mvc.perform(post("/api/v1/contents/" + id + "/renditions/html:transform").header("Authorization", alice)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ready"));
        l = json(mvc.perform(get("/api/v1/contents/" + id + "/renditions").header("Authorization", alice)).andReturn());
        assertEquals("ready", l.get(1).get("status").asString());
        mvc.perform(get("/api/v1/contents/" + id + "/renditions/html").header("Authorization", alice)).andExpect(status().isOk()).andExpect(content().string(Converted));
    }

    @Test
    void aChainIsQueuedAndAModifierIsPassedOn() throws Exception {
        long id = uploadedText(fixture.aliceToken);
        String alice = bearer(fixture.aliceToken);
        MvcResult r = mvc.perform(post("/api/v1/contents/" + id + "/renditions/png:transform").param("modifier", "thumb_64").header("Authorization", alice))
                .andExpect(status().isAccepted()).andReturn();
        assertTrue(r.getResponse().getHeader("Location").endsWith("/renditions/png?modifier=thumb_64"), r.getResponse().getHeader("Location"));
        assertEquals(3, queued.size(), "txt to html to pdf to png");
        runQueue();
        JsonNode l = json(mvc.perform(get("/api/v1/contents/" + id + "/renditions").header("Authorization", alice)).andReturn());
        boolean thumb = false;
        for (JsonNode n : l) {
            thumb |= "png".equals(n.get("format").asString()) && "thumb_64".equals(n.get("modifier").asString()) && "ready".equals(n.get("status").asString());
        }
        assertTrue(thumb, l.toString());
    }

    @Test
    void refusals() throws Exception {
        long id = uploadedText(fixture.aliceToken);
        String alice = bearer(fixture.aliceToken);
        mvc.perform(post("/api/v1/contents/" + id + "/renditions/html:convert").header("Authorization", alice)).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/contents/" + id + "/renditions/html").header("Authorization", alice)).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/contents/" + id + "/renditions/no-such-format:transform").header("Authorization", alice)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/contents/" + id + "/renditions/html:transform").param("modifier", "x y").header("Authorization", alice)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/contents/" + id + "/renditions/csv:transform").header("Authorization", alice)).andExpect(status().isUnprocessableContent());
        queued.clear();
        mvc.perform(post("/api/v1/contents/" + id + "/renditions/html:transform").header("Authorization", bearer(fixture.bobToken))).andExpect(status().isNotFound());
        assertTrue(queued.isEmpty(), "nothing is queued for someone who may not read");
        mvc.perform(post("/api/v1/contents/" + id + "/renditions/html:transform")).andExpect(status().isUnauthorized());
    }
}
