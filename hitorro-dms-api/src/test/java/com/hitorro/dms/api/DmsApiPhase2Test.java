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
}
