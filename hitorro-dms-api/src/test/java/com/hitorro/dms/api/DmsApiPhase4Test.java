/*
 * Copyright (c) 2006-2025 Chris Collins
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package com.hitorro.dms.api;

import com.hitorro.base.objects.Lifecycle;
import com.hitorro.base.objects.VersionableObject;
import com.hitorro.basedms.lifecycle.LifecycleSeeder;
import com.hitorro.basedms.lifecycle.LifecycleService;
import com.hitorro.basedms.rendition.RenditionService;
import com.hitorro.basedms.session.ApiTestSessions;
import com.hitorro.basedms.session.DMSSession;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Phase 4 over HTTP: children, structure, assemblies (diff, render, the delete guard) and lifecycle moves, with the
 * status codes and what a hidden node may say.
 */
@SpringJUnitWebConfig(ApiTestConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DmsApiPhase4Test {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final ApiFixture fixture = new ApiFixture();
    @Autowired
    WebApplicationContext context;
    private MockMvc mvc;
    private RenditionService.Queue oldQueue;

    @BeforeAll
    void database() throws Exception {
        fixture.open(java.nio.file.Files.createTempDirectory("dms-api-phase4"));
        oldQueue = RenditionService.queue;
        RenditionService.queue = (job, delay) -> {
            // no transcoder in the test: the job is not run
        };
        DMSSession s = ApiTestSessions.open();
        com.hitorro.basedms.rendition.FormatSeeder.seed(s, java.util.List.of());
        LifecycleSeeder.seed(s);
        s.commit();
        s.close();
    }

    @BeforeEach
    void mvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    @AfterAll
    void close() {
        RenditionService.queue = oldQueue;
        fixture.close();
    }

    private static String bearer(String t) {
        return "Bearer " + t;
    }

    private JsonNode json(MvcResult r) throws Exception {
        return JSON.readTree(r.getResponse().getContentAsString());
    }

    private String document(String token, String title) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/objects").header("Authorization", bearer(token))
                .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"document\",\"title\":\"" + title + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        return json(r).get("guid").asString();
    }

    private MvcResult addChild(String token, String parent, String child, int expected) throws Exception {
        return mvc.perform(post("/api/v1/objects/" + parent + "/children").header("Authorization", bearer(token))
                .contentType(MediaType.APPLICATION_JSON).content("{\"childGuid\":\"" + child + "\"}"))
                .andExpect(status().is(expected)).andReturn();
    }

    @Test
    void childrenCanBeAddedListedAndRemoved() throws Exception {
        String book = document(fixture.aliceToken, "Book");
        String ch = document(fixture.aliceToken, "Chapter");
        MvcResult added = addChild(fixture.aliceToken, book, ch, 201);
        long id = json(added).get("containmentId").asLong();
        assertEquals(1000, json(added).get("orderNo").asInt());
        mvc.perform(get("/api/v1/objects/" + book + "/children").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].title").value("Chapter")).andExpect(jsonPath("$[0].state").value("resolved"));
        mvc.perform(delete("/api/v1/objects/" + book + "/children").param("containmentId", String.valueOf(id))
                .header("Authorization", bearer(fixture.aliceToken))).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/objects/" + book + "/children").param("containmentId", String.valueOf(id))
                .header("Authorization", bearer(fixture.aliceToken))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/objects/" + book + "/children").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void aCycleIs409AndAnUnknownGuidIs404() throws Exception {
        String a = document(fixture.aliceToken, "A");
        String b = document(fixture.aliceToken, "B");
        addChild(fixture.aliceToken, a, b, 201);
        mvc.perform(post("/api/v1/objects/" + b + "/children").header("Authorization", bearer(fixture.aliceToken))
                .contentType(MediaType.APPLICATION_JSON).content("{\"childGuid\":\"" + a + "\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("conflict"));
        addChild(fixture.aliceToken, a, "nope:does-not-exist", 404);
        mvc.perform(get("/api/v1/objects/nope:does-not-exist/children").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isNotFound());
        // another realm does not see the objects at all
        mvc.perform(get("/api/v1/objects/" + a + "/children").header("Authorization", bearer(fixture.bobToken))).andExpect(status().isNotFound());
    }

    @Test
    void structureTakesALabelAndADepthWithinLimits() throws Exception {
        String book = document(fixture.aliceToken, "Book");
        String ch = document(fixture.aliceToken, "Chapter");
        String sec = document(fixture.aliceToken, "Section");
        addChild(fixture.aliceToken, book, ch, 201);
        addChild(fixture.aliceToken, ch, sec, 201);
        mvc.perform(get("/api/v1/objects/" + book + "/structure").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.children[0].children[0].title").value("Section"));
        mvc.perform(get("/api/v1/objects/" + book + "/structure").param("depth", "1").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.children[0].truncated").value(true));
        mvc.perform(get("/api/v1/objects/" + book + "/structure").param("label", "APPROVED").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.children[0].state").value("unresolved"))
                .andExpect(jsonPath("$.children[0].reason").value(org.hamcrest.Matchers.containsString("APPROVED")));
        mvc.perform(get("/api/v1/objects/" + book + "/structure").param("depth", "0").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/objects/" + book + "/structure").param("depth", "21").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/objects/" + book + "/structure").param("label", "not a label!").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aHiddenNodeHasNoTitleGuidOrName() throws Exception {
        String book = document(fixture.aliceToken, "Book");
        String open = document(fixture.aliceToken, "Open Chapter");
        String secret = document(fixture.adminToken, "Secret Chapter Title");   // alice has no access to the administrator's document
        addChild(fixture.aliceToken, book, open, 201);
        // the administrator may edit alice's book and add the secret chapter
        mvc.perform(post("/api/v1/objects/" + book + "/children").header("Authorization", bearer(fixture.adminToken))
                .contentType(MediaType.APPLICATION_JSON).content("{\"childGuid\":\"" + secret + "\",\"nodeName\":\"Secret Name\"}"))
                .andExpect(status().isCreated());
        MvcResult r = mvc.perform(get("/api/v1/objects/" + book + "/structure").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.children.length()").value(2))
                .andExpect(jsonPath("$.children[1].state").value("hidden"))
                .andExpect(jsonPath("$.children[1].orderNo").value(2000))
                .andExpect(jsonPath("$.children[1].title").doesNotExist())
                .andExpect(jsonPath("$.children[1].guid").doesNotExist())
                .andExpect(jsonPath("$.children[1].nodeName").doesNotExist()).andReturn();
        String body = r.getResponse().getContentAsString();
        assertFalse(body.contains("Secret Chapter Title"));
        assertFalse(body.contains("Secret Name"));
        assertFalse(body.contains(secret));
        assertTrue(body.contains("Open Chapter"));
        // the administrator sees all of it
        mvc.perform(get("/api/v1/objects/" + book + "/structure").header("Authorization", bearer(fixture.adminToken)))
                .andExpect(jsonPath("$.children[1].title").value("Secret Chapter Title"));
    }

    private String assembly(String root, String name) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/assemblies").header("Authorization", bearer(fixture.aliceToken))
                .contentType(MediaType.APPLICATION_JSON).content("{\"rootGuid\":\"" + root + "\",\"name\":\"" + name + "\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.frozen").value(true)).andReturn();
        return json(r).get("guid").asString();
    }

    @Test
    void assembliesAreCreatedReadDiffedAndRendered() throws Exception {
        String book = document(fixture.aliceToken, "Book");
        String ch = document(fixture.aliceToken, "Chapter");
        addChild(fixture.aliceToken, book, ch, 201);
        String a1 = assembly(book, "Release 1");
        mvc.perform(get("/api/v1/assemblies/" + a1).header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Release 1"))
                .andExpect(jsonPath("$.root.children[0].title").value("Chapter"));
        String extra = document(fixture.aliceToken, "Appendix");
        addChild(fixture.aliceToken, book, extra, 201);
        String a2 = assembly(book, "Release 2");
        mvc.perform(get("/api/v1/assemblies/" + a1 + "/diff/" + a2).header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.added.length()").value(1))
                .andExpect(jsonPath("$.added[0].canonicalGuid").value(extra)).andExpect(jsonPath("$.removed.length()").value(0));
        mvc.perform(get("/api/v1/assemblies/nope/diff/" + a2).header("Authorization", bearer(fixture.aliceToken))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/assemblies/" + a1).header("Authorization", bearer(fixture.bobToken))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/assemblies/" + a1 + "/render").param("format", "docx").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/assemblies/" + a1 + "/render").param("format", "pdf").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isConflict()); // the test documents have no content, so there is no PDF to merge
    }

    @Test
    void deletingAVersionAnAssemblyNeedsIs409WithTheAssemblyName() throws Exception {
        String book = document(fixture.aliceToken, "Book");
        String ch = document(fixture.aliceToken, "Chapter");
        addChild(fixture.aliceToken, book, ch, 201);
        assembly(book, "Release Named In The Error");
        mvc.perform(delete("/api/v1/objects/" + ch).header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Release Named In The Error")));
        mvc.perform(get("/api/v1/objects/" + ch).header("Authorization", bearer(fixture.aliceToken))).andExpect(status().isOk());
    }

    private void attachLifecycle(String guid) {
        DMSSession s = ApiTestSessions.open();
        LifecycleService.attach(s, (VersionableObject) s.getObjectFromGuid(guid), LifecycleService.find(s, LifecycleSeeder.DocumentApproval));
        s.commit();
        s.close();
    }

    private MvcResult move(String token, String guid, String how, String state, int expected) throws Exception {
        return mvc.perform(post("/api/v1/objects/" + guid + "/lifecycle/" + how).header("Authorization", bearer(token))
                .contentType(MediaType.APPLICATION_JSON).content("{\"toState\":\"" + state + "\"}"))
                .andExpect(status().is(expected)).andReturn();
    }

    @Test
    void promotionSetsTheLabelIsBlockedByThePredicateAndNeedsThePermit() throws Exception {
        String book = document(fixture.aliceToken, "Book");
        String ch = document(fixture.aliceToken, "Chapter");
        addChild(fixture.aliceToken, book, ch, 201);
        attachLifecycle(book);
        attachLifecycle(ch);
        move(fixture.aliceToken, book, "promote", "Review", 200);
        MvcResult blocked = move(fixture.aliceToken, book, "promote", "Approved", 409);
        assertTrue(json(blocked).get("message").asString().contains("1 of 1"), blocked.getResponse().getContentAsString());
        move(fixture.aliceToken, ch, "promote", "Review", 200);
        move(fixture.aliceToken, ch, "promote", "Approved", 200);
        MvcResult ok = move(fixture.aliceToken, book, "promote", "Approved", 200);
        assertEquals("Approved", json(ok).get("state").asString());
        assertTrue(json(ok).get("labels").toString().contains("APPROVED"));
        move(fixture.aliceToken, book, "promote", "Draft", 400);
        move(fixture.aliceToken, book, "demote", "Review", 200);
        move(fixture.aliceToken, "nope:unknown", "promote", "Review", 404);
        // someone who may read but has no execute-lifecycle permit
        String ro = document(fixture.aliceToken, "Read Only");
        attachLifecycle(ro);
        String acl = "ro-" + java.util.UUID.randomUUID();
        mvc.perform(post("/api/v1/acls").header("Authorization", bearer(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + acl + "\",\"template\":true,\"entries\":[{\"accessor\":\"world\",\"level\":\"READ\"}]}"))
                .andExpect(status().isCreated());
        mvc.perform(put("/api/v1/objects/" + ro + "/acl").header("Authorization", bearer(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"acl\":\"" + acl + "\"}")).andExpect(status().isOk());
        move(fixture.aliceToken, ro, "promote", "Review", 403);
        assertNotNull(Lifecycle.AnyType);
    }
}
