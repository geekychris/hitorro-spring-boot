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

import com.hitorro.dms.api.v1.ObjectsController;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * The API end to end on H2 with security on: create a document, upload a file, make a minor version, list the versions,
 * download with a Range header. Plus who may see what.
 */
@SpringJUnitWebConfig(ApiTestConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DmsApiIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String FileText = "0123456789abcdefghijklmnopqrstuvwxyz";

    Path storeDir;
    protected final ApiFixture fixture = new ApiFixture();
    @Autowired
    WebApplicationContext context;
    private MockMvc mvc;

    /** the database the API runs on; the PostgreSQL variant overrides it */
    protected void openDatabase() throws Exception {
        fixture.open(storeDir);
    }

    @BeforeAll
    void database() throws Exception {
        storeDir = java.nio.file.Files.createTempDirectory("dms-api-store");
        openDatabase();
    }

    @org.junit.jupiter.api.BeforeEach
    void mvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    @AfterAll
    void close() {
        fixture.close();
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    /** a multipart part as the servlet container hands it over: the controller streams it with getInputStream() */
    private static org.springframework.mock.web.MockPart filePart(String name, String text) {
        org.springframework.mock.web.MockPart p = new org.springframework.mock.web.MockPart("file", name, text.getBytes(StandardCharsets.UTF_8));
        p.getHeaders().setContentType(MediaType.TEXT_PLAIN);
        return p;
    }

    private JsonNode json(MvcResult r) throws Exception {
        return JSON.readTree(r.getResponse().getContentAsString());
    }

    private String createDocument(String token, String title) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/objects").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"document\",\"title\":\"" + title + "\",\"note\":\"n\"}"))
                .andExpect(status().isCreated()).andExpect(header().exists("Location")).andReturn();
        return json(r).get("guid").asString();
    }

    @Test
    void createUploadVersionListAndDownloadWithRange() throws Exception {
        String guid = createDocument(fixture.aliceToken, "Quarterly report");
        String auth = bearer(fixture.aliceToken);

        MvcResult up = mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/objects/" + guid + "/contents").part(filePart("report.txt", FileText)).header("Authorization", auth))
                .andExpect(status().isCreated()).andReturn();
        JsonNode content = json(up);
        assertEquals("report.txt", content.get("fileName").asString());
        assertEquals(FileText.length(), content.get("size").asLong());
        long id = content.get("id").asLong();

        mvc.perform(get("/api/v1/objects/" + guid + "/contents").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));

        MvcResult v = mvc.perform(post("/api/v1/objects/" + guid + "/versions").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"minor\"}"))
                .andExpect(status().isCreated()).andReturn();
        JsonNode minor = json(v);
        assertNotEquals(guid, minor.get("guid").asString());
        assertEquals(guid, minor.get("canonicalGuid").asString());
        assertEquals(guid, minor.get("parentGuid").asString());

        mvc.perform(get("/api/v1/objects/" + guid + "/versions").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].guid").value(guid)).andExpect(jsonPath("$[1].guid").value(minor.get("guid").asString()))
                .andExpect(jsonPath("$[1].head").value(true)).andExpect(jsonPath("$[0].head").value(false));

        mvc.perform(get("/api/v1/contents/" + id).header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(header().string("Accept-Ranges", "bytes"))
                .andExpect(content().string(FileText));

        mvc.perform(get("/api/v1/contents/" + id).header("Authorization", auth).header("Range", "bytes=10-15"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 10-15/" + FileText.length()))
                .andExpect(content().string(FileText.substring(10, 16)));
        mvc.perform(get("/api/v1/contents/" + id).header("Authorization", auth).header("Range", "bytes=-4"))
                .andExpect(status().isPartialContent()).andExpect(content().string(FileText.substring(FileText.length() - 4)));
        mvc.perform(get("/api/v1/contents/" + id).header("Authorization", auth).header("Range", "bytes=30-"))
                .andExpect(status().isPartialContent()).andExpect(content().string(FileText.substring(30)));
        mvc.perform(get("/api/v1/contents/" + id).header("Authorization", auth).header("Range", "bytes=500-600"))
                .andExpect(status().isRequestedRangeNotSatisfiable())
                .andExpect(header().string("Content-Range", "bytes */" + FileText.length()));
    }

    @Test
    void outsiderGets404EverywhereAndSeesNothingInLists() throws Exception {
        String guid = createDocument(fixture.aliceToken, "Alice only " + System.nanoTime());
        long id = json(mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/objects/" + guid + "/contents").part(filePart("a.txt", "secret"))
                .header("Authorization", bearer(fixture.aliceToken))).andReturn()).get("id").asLong();
        String bob = bearer(fixture.bobToken);

        String missing = mvc.perform(get("/api/v1/objects/doc:no-such-object").header("Authorization", bob))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        // unknown and invisible look the same
        mvc.perform(get("/api/v1/objects/" + guid).header("Authorization", bob)).andExpect(status().isNotFound())
                .andExpect(content().string(missing));
        mvc.perform(get("/api/v1/objects/" + guid + "/versions").header("Authorization", bob)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/objects/" + guid + "/contents").header("Authorization", bob)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/contents/" + id).header("Authorization", bob)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/contents/987654321").header("Authorization", bob)).andExpect(status().isNotFound()).andExpect(content().string(missing));
        mvc.perform(patch("/api/v1/objects/" + guid).header("Authorization", bob).contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"x\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/objects/" + guid).header("Authorization", bob)).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/objects/" + guid + "/versions").header("Authorization", bob).contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"minor\"}")).andExpect(status().isNotFound());

        MvcResult bobList = mvc.perform(get("/api/v1/objects?size=200").header("Authorization", bob)).andExpect(status().isOk()).andReturn();
        for (JsonNode item : json(bobList).get("items")) {
            assertNotEquals(guid, item.get("guid").asString());
        }
        MvcResult aliceList = mvc.perform(get("/api/v1/objects?type=document&size=200").header("Authorization", bearer(fixture.aliceToken))).andReturn();
        boolean found = false;
        for (JsonNode item : json(aliceList).get("items")) {
            found |= guid.equals(item.get("guid").asString());
        }
        assertTrue(found, "the owner lists the document");
        // an admin sees across realms
        mvc.perform(get("/api/v1/objects/" + guid).header("Authorization", bearer(fixture.adminToken))).andExpect(status().isOk());
        // and the bytes are intact for the owner
        mvc.perform(get("/api/v1/contents/" + id).header("Authorization", bearer(fixture.aliceToken))).andExpect(content().string("secret"));
    }

    @Test
    void patchAndDelete() throws Exception {
        String guid = createDocument(fixture.aliceToken, "Old title");
        String auth = bearer(fixture.aliceToken);
        mvc.perform(patch("/api/v1/objects/" + guid).header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"New title\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.title").value("New title")).andExpect(jsonPath("$.note").value("n"));
        mvc.perform(get("/api/v1/objects/" + guid).header("Authorization", auth)).andExpect(jsonPath("$.title").value("New title"));
        mvc.perform(delete("/api/v1/objects/" + guid).header("Authorization", auth)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/objects/" + guid).header("Authorization", auth)).andExpect(status().isNotFound());
    }

    @Test
    void listFiltersByTypeTextAndContainerAndPages() throws Exception {
        String tag = "zq" + Long.toHexString(System.nanoTime());
        String auth = bearer(fixture.aliceToken);
        for (int i = 0; i < 3; i++) {
            createDocument(fixture.aliceToken, tag + "-" + i);
        }
        createDocument(fixture.aliceToken, "other-" + tag.length());
        mvc.perform(get("/api/v1/objects?type=document&q=" + tag).header("Authorization", auth))
                .andExpect(jsonPath("$.total").value(3));
        mvc.perform(get("/api/v1/objects?type=document&q=" + tag + "&size=2&page=1").header("Authorization", auth))
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.total").value(3)).andExpect(jsonPath("$.page").value(1));
        // like wildcards in q are literal
        mvc.perform(get("/api/v1/objects?type=document&q=%25").header("Authorization", auth)).andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/v1/objects?type=document&q=" + tag + "' or '1'='1").header("Authorization", auth)).andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/v1/objects?type=bogus").header("Authorization", auth)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/objects?size=0").header("Authorization", auth)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/objects?size=100000").header("Authorization", auth)).andExpect(jsonPath("$.size").value(200));
        mvc.perform(get("/api/v1/objects?container=doc:nope").header("Authorization", auth)).andExpect(status().isNotFound());
    }

    @Test
    void documentsCanBeAddedToAContainerAndListedFromIt() throws Exception {
        String auth = bearer(fixture.aliceToken);
        String folder = json(mvc.perform(post("/api/v1/objects").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"folder\",\"title\":\"Reports\"}")).andExpect(status().isCreated()).andReturn()).get("guid").asString();
        String inside = json(mvc.perform(post("/api/v1/objects").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"document\",\"title\":\"In folder\",\"container\":\"" + folder + "\"}")).andExpect(status().isCreated()).andReturn()).get("guid").asString();
        String outside = createDocument(fixture.aliceToken, "Outside the folder");
        MvcResult list = mvc.perform(get("/api/v1/objects?container=" + folder).header("Authorization", auth)).andExpect(status().isOk()).andReturn();
        JsonNode items = json(list).get("items");
        assertEquals(1, items.size());
        assertEquals(inside, items.get(0).get("guid").asString());
        assertNotEquals(outside, items.get(0).get("guid").asString());
        // another realm cannot even name the container
        mvc.perform(get("/api/v1/objects?container=" + folder).header("Authorization", bearer(fixture.bobToken))).andExpect(status().isNotFound());
    }

    @Test
    void versioningRules() throws Exception {
        String guid = createDocument(fixture.aliceToken, "Versioned");
        String auth = bearer(fixture.aliceToken);
        mvc.perform(post("/api/v1/objects/" + guid + "/versions").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"major\"}")).andExpect(status().isCreated()).andExpect(jsonPath("$.versionLabel").exists());
        // the original is no longer the head: extending it again is a conflict, a branch is fine
        mvc.perform(post("/api/v1/objects/" + guid + "/versions").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"minor\"}")).andExpect(status().isConflict());
        mvc.perform(post("/api/v1/objects/" + guid + "/versions").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"branch\"}")).andExpect(status().isCreated());
        mvc.perform(post("/api/v1/objects/" + guid + "/versions").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"sideways\"}")).andExpect(status().isBadRequest());
    }

    @Test
    void escapeLikeMakesWildcardsLiteral() {
        assertEquals("100!%!_!!", ObjectsController.escapeLike("100%_!"));
    }

    @Test
    void uploadNeedsAFilePart() throws Exception {
        String guid = createDocument(fixture.aliceToken, "No file");
        mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/objects/" + guid + "/contents")
                .file(new MockMultipartFile("other", "x.txt", "text/plain", "x".getBytes(StandardCharsets.UTF_8)))
                .header("Authorization", bearer(fixture.aliceToken))).andExpect(status().isBadRequest());
    }
}
