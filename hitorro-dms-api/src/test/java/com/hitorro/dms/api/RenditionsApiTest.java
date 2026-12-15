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

import com.hitorro.base.objects.ContentType;
import com.hitorro.basedms.cache.ContentTypeCache;
import com.hitorro.basedms.rendition.FormatSeeder;
import com.hitorro.basedms.rendition.RenditionService;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.basedms.transformer.ConvertionEdge;
import com.hitorro.basedms.transformer.TransformJobParameters;
import com.hitorro.basedms.transformer.TransformMethod;
import com.hitorro.util.basefile.fs.BaseFile;
import com.hitorro.util.basefile.fs.BaseFileSystem;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockPart;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * GET /api/v1/contents/{id}/renditions/{format}: 202 while it is queued (once), 200 with the bytes when it is ready, 404
 * for what the caller may not read, 400 for a format that does not exist. The converter is a fake; the queue is run by
 * the test, the store and the rest are the real ones.
 */
@SpringJUnitWebConfig(ApiTestConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RenditionsApiTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String Converted = "converted-by-the-fake";

    private final ApiFixture fixture = new ApiFixture();
    @Autowired
    WebApplicationContext context;
    private MockMvc mvc;
    private final List<TransformJobParameters> queued = new ArrayList<>();
    private Object oldEdges;
    private Object oldMethods;
    private Object oldQueue;

    @BeforeAll
    void setUp() throws Exception {
        fixture.open(Files.createTempDirectory("dms-api-renditions"));
        ContentType html = new ContentType();
        html.setMimeType("text/html");
        ContentTypeCache.getCache().register(html);
        ContentType plain = new ContentType();
        plain.setMimeType("text/plain");
        ContentTypeCache.getCache().register(plain);

        ConvertionEdge e = new ConvertionEdge();
        e.setSourceMimeType("text/plain");
        e.setTargetMimeType("text/html");
        e.setTransformerName("fake-txt2html");
        e.setTransformerMethod("fake-txt2html");
        List<ConvertionEdge> graph = List.of(e);
        TransformMethod fake = new TransformMethod() {
            @Override
            public String getMethodName() {
                return "fake-txt2html";
            }

            @Override
            public BaseFile convert(BaseFile f, String id, String parameters, String notifyGuid, int maxWait) throws java.io.IOException {
                Path tmp = Files.createTempFile("rendition-", ".html");
                Files.writeString(tmp, Converted);
                tmp.toFile().deleteOnExit();
                return BaseFileSystem.getBaseFileFromPath("file:" + tmp);
            }

            @Override
            public boolean ensureServiceAvailable() {
                return true;
            }
        };
        oldEdges = RenditionService.edges;
        oldMethods = RenditionService.methods;
        oldQueue = RenditionService.queue;
        RenditionService.edges = () -> graph;
        RenditionService.methods = n -> "fake-txt2html".equals(n) ? fake : null;
        RenditionService.queue = (job, delay) -> queued.add(job);
        DMSSession s = com.hitorro.basedms.session.ApiTestSessions.open();
        FormatSeeder.seed(s, graph);
        s.commit();
        s.close();
    }

    @SuppressWarnings("unchecked")
    @AfterAll
    void tearDown() {
        RenditionService.edges = (java.util.function.Supplier<List<ConvertionEdge>>) oldEdges;
        RenditionService.methods = (java.util.function.Function<String, TransformMethod>) oldMethods;
        RenditionService.queue = (RenditionService.Queue) oldQueue;
        fixture.close();
    }

    @org.junit.jupiter.api.BeforeEach
    void mvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    private long uploadedText(String token) throws Exception {
        String auth = "Bearer " + token;
        MvcResult doc = mvc.perform(post("/api/v1/objects").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"document\",\"title\":\"rendered\"}")).andExpect(status().isCreated()).andReturn();
        String guid = JSON.readTree(doc.getResponse().getContentAsString()).get("guid").asString();
        MockPart part = new MockPart("file", "note.txt", "hello".getBytes(StandardCharsets.UTF_8));
        part.getHeaders().setContentType(MediaType.TEXT_PLAIN);
        MvcResult up = mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/objects/" + guid + "/contents").part(part).header("Authorization", auth))
                .andExpect(status().isCreated()).andReturn();
        JsonNode c = JSON.readTree(up.getResponse().getContentAsString());
        return c.get("id").asLong();
    }

    @Test
    void anUnseenFormatIs202ThenReadyIs200WithTheBytes() throws Exception {
        long id = uploadedText(fixture.aliceToken);
        String auth = "Bearer " + fixture.aliceToken;
        queued.clear();
        mvc.perform(get("/api/v1/contents/" + id + "/renditions/html").header("Authorization", auth))
                .andExpect(status().isAccepted()).andExpect(header().exists("Retry-After")).andExpect(jsonPath("$.status").value("pending"));
        mvc.perform(get("/api/v1/contents/" + id + "/renditions/html").header("Authorization", auth)).andExpect(status().isAccepted());
        assertEquals(1, queued.size(), "asked twice, queued once");

        DMSSession s = com.hitorro.basedms.session.ApiTestSessions.open();
        RenditionService.execute(s, queued.get(0));
        mvc.perform(get("/api/v1/contents/" + id + "/renditions/html").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(content().string(Converted));
    }

    @Test
    void whoCannotReadTheFileGets404AndAnUnknownFormatIs400() throws Exception {
        long id = uploadedText(fixture.aliceToken);
        queued.clear();
        mvc.perform(get("/api/v1/contents/" + id + "/renditions/html").header("Authorization", "Bearer " + fixture.bobToken))
                .andExpect(status().isNotFound());
        assertTrue(queued.isEmpty(), "nothing is queued for someone who may not read");
        mvc.perform(get("/api/v1/contents/987654321/renditions/html").header("Authorization", "Bearer " + fixture.aliceToken))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/contents/" + id + "/renditions/no-such-format").header("Authorization", "Bearer " + fixture.aliceToken))
                .andExpect(status().isBadRequest());
    }
}
