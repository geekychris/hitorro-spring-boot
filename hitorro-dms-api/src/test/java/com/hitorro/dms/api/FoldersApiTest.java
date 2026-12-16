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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** /api/v1/folders and /api/v1/objects/{guid}/move|link|unlink: status codes and the effect on the tree. */
@SpringJUnitWebConfig(ApiTestConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FoldersApiTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    Path storeDir;
    protected final ApiFixture fixture = new ApiFixture();
    @Autowired
    WebApplicationContext context;
    private MockMvc mvc;
    private final String root = "t" + UUID.randomUUID().toString().substring(0, 8);

    protected void openDatabase() throws Exception {
        fixture.open(storeDir);
    }

    @BeforeAll
    void database() throws Exception {
        storeDir = java.nio.file.Files.createTempDirectory("dms-api-folders");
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

    private JsonNode json(MvcResult r) throws Exception {
        return JSON.readTree(r.getResponse().getContentAsString());
    }

    private String p(String rest) {
        return "/" + root + rest;
    }

    private JsonNode mkdirs(String token, String path) throws Exception {
        return json(mvc.perform(post("/api/v1/folders").header("Authorization", bearer(token)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"path\":\"" + path + "\"}")).andExpect(status().isCreated()).andExpect(header().exists("Location")).andReturn());
    }

    private String guidAt(String token, String path) throws Exception {
        return json(mvc.perform(get("/api/v1/folders").param("path", path).header("Authorization", bearer(token)))
                .andExpect(status().isOk()).andReturn()).get("guid").asString();
    }

    private String document(String token, String title, String containerGuid) throws Exception {
        return json(mvc.perform(post("/api/v1/objects").header("Authorization", bearer(token)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"document\",\"title\":\"" + title + "\",\"container\":\"" + containerGuid + "\"}"))
                .andExpect(status().isCreated()).andReturn()).get("guid").asString();
    }

    @Test
    void createUnderAParentReturnsTheFullPathLikeALaterGet() throws Exception {
        JsonNode parent = mkdirs(fixture.adminToken, "/" + root);
        JsonNode created = json(mvc.perform(post("/api/v1/folders").header("Authorization", bearer(fixture.adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"parent\":\"" + parent.get("guid").asString() + "\",\"name\":\"Demo-1\"}"))
                .andExpect(status().isCreated()).andReturn());
        String returned = created.get("path").asString();
        assertEquals(p("/Demo-1"), returned);
        JsonNode got = json(mvc.perform(get("/api/v1/folders").param("path", returned).header("Authorization", bearer(fixture.adminToken)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(returned, got.get("path").asString());
    }

    @Test
    void createWithAParentAndARelativePathDoesNotDropTheParent() throws Exception {
        // a client that sends the parent guid plus the new folder's name as "path" must not get a top-level /Demo-2 back
        JsonNode parent = mkdirs(fixture.adminToken, "/" + root);
        JsonNode created = json(mvc.perform(post("/api/v1/folders").header("Authorization", bearer(fixture.adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"parent\":\"" + parent.get("guid").asString() + "\",\"path\":\"Demo-2\"}"))
                .andReturn());
        assertEquals(p("/Demo-2"), created.get("path").asString(), "the parent was dropped from the returned path");
        mvc.perform(get("/api/v1/folders").param("path", created.get("path").asString()).header("Authorization", bearer(fixture.adminToken)))
                .andExpect(status().isOk());
    }

    @Test
    void anAdministratorMakesAPathAndFindsItCaseInsensitively() throws Exception {
        JsonNode c = mkdirs(fixture.adminToken, p("/A/B/C"));
        assertEquals(p("/A/B/C"), c.get("path").asString());
        assertEquals("C", c.get("name").asString());
        assertFalse(c.get("cabinet").asBoolean());
        mvc.perform(get("/api/v1/folders").param("path", p("/a/b/c").toUpperCase()).header("Authorization", bearer(fixture.adminToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.path").value(p("/A/B/C")));
        mvc.perform(get("/api/v1/folders").param("path", p("/nope")).header("Authorization", bearer(fixture.adminToken)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/folders").param("path", "/a/../b").header("Authorization", bearer(fixture.adminToken)))
                .andExpect(status().isBadRequest());
        mkdirs(fixture.adminToken, p("/A/B/C"));   // idempotent
    }

    @Test
    void withoutATokenEverythingIs401() throws Exception {
        mvc.perform(get("/api/v1/folders").param("path", "/x")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/folders").contentType(MediaType.APPLICATION_JSON).content("{\"path\":\"/x\"}")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/folders/f:1/children")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/objects/d:1/move").contentType(MediaType.APPLICATION_JSON).content("{\"to\":\"f:1\"}")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/objects/d:1/link").contentType(MediaType.APPLICATION_JSON).content("{\"folder\":\"f:1\"}")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/objects/d:1/unlink").contentType(MediaType.APPLICATION_JSON).content("{\"folder\":\"f:1\"}")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/contents/1/renditions/pdf")).andExpect(status().isUnauthorized());
    }

    @Test
    void aCabinetNeedsAnAdministrator() throws Exception {
        mvc.perform(post("/api/v1/folders").header("Authorization", bearer(fixture.aliceToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"path\":\"" + p("-alice") + "\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/folders").header("Authorization", bearer(fixture.aliceToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"alice-cabinet-" + root + "\"}")).andExpect(status().isForbidden());
    }

    @Test
    void aSiblingWithTheSameNameIs409AndBadNamesAre400() throws Exception {
        String parent = mkdirs(fixture.adminToken, p("/D")).get("guid").asString();
        mvc.perform(post("/api/v1/folders").header("Authorization", bearer(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"parent\":\"" + parent + "\",\"name\":\"x\"}")).andExpect(status().isCreated());
        mvc.perform(post("/api/v1/folders").header("Authorization", bearer(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"parent\":\"" + parent + "\",\"name\":\"X\"}")).andExpect(status().isConflict());
        mvc.perform(post("/api/v1/folders").header("Authorization", bearer(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"parent\":\"" + parent + "\",\"name\":\"a/b\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/folders").header("Authorization", bearer(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/folders").header("Authorization", bearer(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"parent\":\"no-such\",\"name\":\"y\"}")).andExpect(status().isNotFound());
    }

    @Test
    void movingAFolderRewritesEveryDescendantPath() throws Exception {
        mkdirs(fixture.adminToken, p("/M/B/C"));
        mkdirs(fixture.adminToken, p("/N"));
        String b = guidAt(fixture.adminToken, p("/M/B"));
        String n = guidAt(fixture.adminToken, p("/N"));
        mvc.perform(post("/api/v1/objects/" + b + "/move").header("Authorization", bearer(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"to\":\"" + n + "\"}")).andExpect(status().isOk());
        guidAt(fixture.adminToken, p("/N/B/C"));
        mvc.perform(get("/api/v1/folders").param("path", p("/M/B/C")).header("Authorization", bearer(fixture.adminToken))).andExpect(status().isNotFound());
        // below itself
        String c = guidAt(fixture.adminToken, p("/N/B/C"));
        mvc.perform(post("/api/v1/objects/" + n + "/move").header("Authorization", bearer(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"to\":\"" + c + "\"}")).andExpect(status().isBadRequest());
    }

    @Test
    void anObjectLinkedIntoTwoFoldersListsInBothAndKeepsTheLinkWhenMoved() throws Exception {
        String f1 = mkdirs(fixture.adminToken, p("/F1")).get("guid").asString();
        String f2 = mkdirs(fixture.adminToken, p("/F2")).get("guid").asString();
        String f3 = mkdirs(fixture.adminToken, p("/F3")).get("guid").asString();
        mkdirs(fixture.adminToken, p("/F1/sub"));
        String auth = bearer(fixture.adminToken);
        String doc = document(fixture.adminToken, "filed", f1);

        mvc.perform(post("/api/v1/objects/" + doc + "/link").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"folder\":\"" + f1 + "\"}")).andExpect(status().isOk());
        mvc.perform(post("/api/v1/objects/" + doc + "/link").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"folder\":\"" + f2 + "\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.links.length()").value(1));

        // the primary folder cannot be unlinked
        mvc.perform(post("/api/v1/objects/" + doc + "/unlink").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"folder\":\"" + f1 + "\"}")).andExpect(status().isBadRequest());

        // folders first, then objects
        mvc.perform(get("/api/v1/folders/" + f1 + "/children").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].type").value("folder")).andExpect(jsonPath("$.items[1].guid").value(doc));
        mvc.perform(get("/api/v1/folders/" + f2 + "/children").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].guid").value(doc));

        mvc.perform(post("/api/v1/objects/" + doc + "/move").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"to\":\"" + f3 + "\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.primary").value(f3)).andExpect(jsonPath("$.links[0]").value(f2));
        mvc.perform(get("/api/v1/folders/" + f2 + "/children").header("Authorization", auth))
                .andExpect(jsonPath("$.items[0].guid").value(doc));
        mvc.perform(get("/api/v1/folders/" + f1 + "/children").header("Authorization", auth)).andExpect(jsonPath("$.total").value(1));

        mvc.perform(post("/api/v1/objects/" + doc + "/unlink").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"folder\":\"" + f2 + "\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.links.length()").value(0));
        mvc.perform(get("/api/v1/folders/" + f2 + "/children").header("Authorization", auth)).andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void unknownOrNotAFolderIs404AndBadParametersAre400() throws Exception {
        String auth = bearer(fixture.adminToken);
        String f = mkdirs(fixture.adminToken, p("/Q")).get("guid").asString();
        String doc = document(fixture.adminToken, "d", f);
        mvc.perform(get("/api/v1/folders/no-such/children").header("Authorization", auth)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/folders/" + doc + "/children").header("Authorization", auth)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/folders/" + f + "/children").param("page", "-1").header("Authorization", auth)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/objects/" + doc + "/move").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/objects/" + doc + "/link").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"folder\":\"" + doc + "\"}")).andExpect(status().isNotFound());
    }

    @Test
    void aUserWithoutRightsOnTheFolderGetsNotFoundOrForbiddenNeverData() throws Exception {
        String f = mkdirs(fixture.adminToken, p("/Priv")).get("guid").asString();
        String doc = document(fixture.adminToken, "secret", f);
        // bob is in another realm: the folder is not visible to him
        String bob = bearer(fixture.bobToken);
        mvc.perform(get("/api/v1/folders").param("path", p("/Priv")).header("Authorization", bob)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/folders/" + f + "/children").header("Authorization", bob)).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/objects/" + doc + "/move").header("Authorization", bob).contentType(MediaType.APPLICATION_JSON)
                .content("{\"to\":\"" + f + "\"}")).andExpect(status().isNotFound());
    }
}
