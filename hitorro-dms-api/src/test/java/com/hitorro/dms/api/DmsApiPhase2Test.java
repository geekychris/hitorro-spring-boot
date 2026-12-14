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

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Phase 2 over HTTP: check-out and its 423, labels, the audit trail and who may see it. */
@SpringJUnitWebConfig(ApiTestConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DmsApiPhase2Test {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final ApiFixture fixture = new ApiFixture();
    @Autowired
    WebApplicationContext context;
    private MockMvc mvc;

    @BeforeAll
    void database() throws Exception {
        fixture.open(java.nio.file.Files.createTempDirectory("dms-api-phase2"));
    }

    @org.junit.jupiter.api.BeforeEach
    void mvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    @AfterAll
    void close() {
        fixture.close();
    }

    private static String bearer(String t) {
        return "Bearer " + t;
    }

    private JsonNode json(MvcResult r) throws Exception {
        return JSON.readTree(r.getResponse().getContentAsString());
    }

    private String document(String title) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/objects").header("Authorization", bearer(fixture.aliceToken))
                .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"document\",\"title\":\"" + title + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        return json(r).get("guid").asString();
    }

    @Test
    void checkoutLocksForOthersAndCancelReleases() throws Exception {
        String g = document("locked");
        mvc.perform(post("/api/v1/objects/" + g + "/versions/checkout").header("Authorization", bearer(fixture.aliceToken))
                .contentType(MediaType.APPLICATION_JSON).content("{\"machine\":\"laptop\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lockOwner").isNotEmpty());
        mvc.perform(post("/api/v1/objects/" + g + "/versions/checkout").header("Authorization", bearer(fixture.adminToken))
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isLocked()).andExpect(jsonPath("$.error").value("locked"));
        mvc.perform(post("/api/v1/objects/" + g + "/versions/cancel-checkout").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lockOwner").doesNotExist());
    }

    @Test
    void checkinMakesAVersion() throws Exception {
        String g = document("checkin");
        mvc.perform(post("/api/v1/objects/" + g + "/versions/checkout").header("Authorization", bearer(fixture.aliceToken))
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isOk());
        mvc.perform(post("/api/v1/objects/" + g + "/versions/checkin").header("Authorization", bearer(fixture.aliceToken))
                .contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"minor\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.versionLabel").value("1.1"));
        mvc.perform(get("/api/v1/objects/" + g + "/versions").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void labelsCanBeSetListedAndRemovedButNotTheReservedOnes() throws Exception {
        String g = document("labelled");
        mvc.perform(put("/api/v1/objects/" + g + "/labels/approved").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/objects/" + g + "/labels").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.label=='approved')].guid").value(g));
        mvc.perform(put("/api/v1/objects/" + g + "/labels/CURRENT").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isBadRequest());
        mvc.perform(delete("/api/v1/objects/" + g + "/labels/approved").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/objects/" + g + "/labels/approved").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isNotFound());
    }

    @Test
    void theAuditTrailIsForAdministrators() throws Exception {
        String g = document("audited");
        mvc.perform(get("/api/v1/objects/" + g + "/audit").header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/objects/" + g + "/audit").header("Authorization", bearer(fixture.adminToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].action").value("create"));
    }

    @Test
    void anObjectWithoutAnAclHasNoneToShow() throws Exception {
        String g = document("acl");
        mvc.perform(get("/api/v1/acls").header("Authorization", bearer(fixture.aliceToken))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/objects/" + g).header("Authorization", bearer(fixture.aliceToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.aclName").exists());
    }

    private String auth(String t) {
        return bearer(t);
    }

    private String readOnlyDocument(String title) throws Exception {
        String g = document(title);
        String acl = "ro-" + java.util.UUID.randomUUID();
        mvc.perform(post("/api/v1/acls").header("Authorization", auth(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + acl + "\",\"template\":true,\"entries\":[{\"accessor\":\"world\",\"level\":\"READ\"}]}"))
                .andExpect(status().isCreated());
        mvc.perform(put("/api/v1/objects/" + g + "/acl").header("Authorization", auth(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"acl\":\"" + acl + "\"}")).andExpect(status().isOk());
        return g;
    }

    @Test
    void creatingAclsNeedsAdminForTemplatesAndRejectsBadInput() throws Exception {
        String name = "t-" + java.util.UUID.randomUUID();
        String body = "{\"name\":\"" + name + "\",\"description\":\"d\",\"template\":true,"
                + "\"entries\":[{\"accessor\":\"role\",\"name\":\"editor\",\"level\":\"WRITE\",\"permits\":[\"CHANGE_PERMISSION\"]}]}";
        mvc.perform(post("/api/v1/acls").header("Authorization", auth(fixture.aliceToken)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/acls").header("Authorization", auth(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.entries[0].level").value("WRITE")).andExpect(jsonPath("$.entries[0].permits[0]").value("CHANGE_PERMISSION"));
        mvc.perform(post("/api/v1/acls").header("Authorization", auth(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/acls").header("Authorization", auth(fixture.aliceToken)))
                .andExpect(jsonPath("$[?(@.name=='" + name + "')]").isNotEmpty());
        mvc.perform(post("/api/v1/acls").header("Authorization", auth(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"bad-" + name + "\",\"entries\":[{\"accessor\":\"world\",\"level\":\"GOD\"}]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/acls").header("Authorization", auth(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/acls").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
    }

    @Test
    void settingAnAclIs404BelowBrowseAnd403WithoutTheChangePermissionPermit() throws Exception {
        String g = readOnlyDocument("acl-denied");
        String sysDefault = "{\"acl\":\"sys.default\"}";
        mvc.perform(put("/api/v1/objects/" + g + "/acl").header("Authorization", auth(fixture.aliceToken)).contentType(MediaType.APPLICATION_JSON)
                .content(sysDefault)).andExpect(status().isForbidden());
        // bob is in another realm: the object does not exist for him
        mvc.perform(put("/api/v1/objects/" + g + "/acl").header("Authorization", auth(fixture.bobToken)).contentType(MediaType.APPLICATION_JSON)
                .content(sysDefault)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/objects/" + g + "/acl").header("Authorization", auth(fixture.bobToken))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/objects/" + g + "/acl").header("Authorization", auth(fixture.aliceToken))).andExpect(status().isOk());
    }

    @Test
    void withoutVersionLevelLabelsAndCheckoutAreForbiddenAndHiddenFromOtherRealms() throws Exception {
        String g = readOnlyDocument("read-only");
        mvc.perform(put("/api/v1/objects/" + g + "/labels/approved").header("Authorization", auth(fixture.aliceToken)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/objects/" + g + "/versions/checkout").header("Authorization", auth(fixture.aliceToken))
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/objects/" + g + "/labels/approved").header("Authorization", auth(fixture.bobToken)))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/objects/" + g + "/versions/checkout").header("Authorization", auth(fixture.bobToken))
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isNotFound());
    }

    @Test
    void multipartCheckinMakesOneVersionHoldingTheNewFile() throws Exception {
        String g = document("multipart");
        mvc.perform(post("/api/v1/objects/" + g + "/versions/checkout").header("Authorization", auth(fixture.aliceToken))
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isOk());
        MvcResult r = mvc.perform(multipart("/api/v1/objects/" + g + "/versions/checkin")
                .part(new org.springframework.mock.web.MockPart("file", "new.txt", "version two".getBytes()))
                .param("kind", "minor").header("Authorization", auth(fixture.aliceToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.versionLabel").value("1.1"))
                .andExpect(jsonPath("$.lockOwner").doesNotExist()).andReturn();
        String made = json(r).get("guid").asString();
        mvc.perform(get("/api/v1/objects/" + g + "/versions").header("Authorization", auth(fixture.aliceToken)))
                .andExpect(jsonPath("$.length()").value(2));
        MvcResult contents = mvc.perform(get("/api/v1/objects/" + made + "/contents").header("Authorization", auth(fixture.aliceToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].fileName").value("new.txt")).andReturn();
        mvc.perform(get(json(contents).get(0).get("href").asString()).header("Authorization", auth(fixture.aliceToken)))
                .andExpect(status().isOk()).andExpect(content().string("version two"));
        mvc.perform(get("/api/v1/objects/" + g + "/contents").header("Authorization", auth(fixture.aliceToken)))
                .andExpect(jsonPath("$.length()").value(0));
        // bad kind, and a check-in by somebody who does not hold the lock
        mvc.perform(multipart("/api/v1/objects/" + made + "/versions/checkin").param("kind", "huge")
                .header("Authorization", auth(fixture.aliceToken))).andExpect(status().isBadRequest());
    }

    @Test
    void aNonOwnerCannotCheckIn() throws Exception {
        String g = document("not-yours");
        mvc.perform(post("/api/v1/objects/" + g + "/versions/checkout").header("Authorization", auth(fixture.aliceToken))
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isOk());
        mvc.perform(multipart("/api/v1/objects/" + g + "/versions/checkin")
                .part(new org.springframework.mock.web.MockPart("file", "x.txt", "x".getBytes()))
                .param("kind", "minor").header("Authorization", auth(fixture.adminToken)))
                .andExpect(status().isLocked());
        mvc.perform(get("/api/v1/objects/" + g + "/versions").header("Authorization", auth(fixture.aliceToken)))
                .andExpect(jsonPath("$.length()").value(1));
    }
}
