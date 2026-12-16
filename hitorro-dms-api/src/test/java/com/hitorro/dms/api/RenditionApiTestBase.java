package com.hitorro.dms.api;

import com.hitorro.base.objects.ContentType;
import com.hitorro.basedms.cache.ContentTypeCache;
import com.hitorro.basedms.rendition.FormatSeeder;
import com.hitorro.basedms.rendition.RenditionService;
import com.hitorro.basedms.session.ApiTestSessions;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.basedms.transformer.ConvertionEdge;
import com.hitorro.basedms.transformer.TransformJobParameters;
import com.hitorro.basedms.transformer.TransformMethod;
import com.hitorro.util.basefile.fs.BaseFile;
import com.hitorro.util.basefile.fs.BaseFileSystem;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What the HITORRO-92 API tests share: the API on a database (H2, or PostgreSQL in the subclasses that say so), fake
 * converters (txt to html to pdf to png) that can be switched off, a queue the test runs by hand, and helpers.
 */
@SpringJUnitWebConfig(ApiTestConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class RenditionApiTestBase {
    static final ObjectMapper JSON = new ObjectMapper();
    static final String Converted = "converted-by-the-fake";

    protected final ApiFixture fixture = new ApiFixture();
    @Autowired
    WebApplicationContext context;
    protected MockMvc mvc;
    protected final List<TransformJobParameters> queued = new ArrayList<>();
    /** converter name to "installed"; absent means installed */
    protected final Map<String, Boolean> installed = new ConcurrentHashMap<>();
    protected Path storeDir;

    private Supplier<List<ConvertionEdge>> oldEdges;
    private Function<String, TransformMethod> oldMethods;
    private RenditionService.Queue oldQueue;

    /** the database the API runs on; the PostgreSQL variants override it */
    protected void openDatabase() throws Exception {
        fixture.open(storeDir);
    }

    private static ConvertionEdge edge(String from, String to, String method) {
        ConvertionEdge e = new ConvertionEdge();
        e.setSourceMimeType(from);
        e.setTargetMimeType(to);
        e.setTransformerName(method);
        e.setTransformerMethod(method);
        return e;
    }

    private TransformMethod fake(String name) {
        return new TransformMethod() {
            @Override
            public String getMethodName() {
                return name;
            }

            @Override
            public BaseFile convert(BaseFile f, String id, String parameters, String notifyGuid, int maxWait) throws java.io.IOException {
                Path tmp = Files.createTempFile("rendition-", ".out");
                Files.writeString(tmp, Converted);
                tmp.toFile().deleteOnExit();
                return BaseFileSystem.getBaseFileFromPath("file:" + tmp);
            }

            @Override
            public boolean ensureServiceAvailable() {
                return installed.getOrDefault(name, true);
            }
        };
    }

    @SuppressWarnings("unchecked")
    @BeforeAll
    void database() throws Exception {
        storeDir = Files.createTempDirectory("dms-api-hitorro92");
        openDatabase();
        for (String mime : List.of("text/html", "application/pdf", "image/png", "text/csv")) {
            ContentType ct = new ContentType();
            ct.setMimeType(mime);
            ContentTypeCache.getCache().register(ct);
        }
        List<ConvertionEdge> graph = List.of(edge("text/plain", "text/html", "fake-txt2html"),
                edge("text/html", "application/pdf", "fake-html2pdf"), edge("application/pdf", "image/png", "fake-pdf2png"));
        Map<String, TransformMethod> methods = Map.of("fake-txt2html", fake("fake-txt2html"), "fake-html2pdf", fake("fake-html2pdf"),
                "fake-pdf2png", fake("fake-pdf2png"));
        oldEdges = RenditionService.edges;
        oldMethods = RenditionService.methods;
        oldQueue = RenditionService.queue;
        RenditionService.edges = () -> graph;
        RenditionService.methods = methods::get;
        RenditionService.queue = (job, delay) -> queued.add(job);
        DMSSession s = ApiTestSessions.open();
        FormatSeeder.seed(s, graph);
        FormatSeeder.ensureForMime(s, "text/csv");   // a format no conversion reaches
        com.hitorro.basedms.lifecycle.LifecycleSeeder.seed(s);
        s.commit();
        s.close();
    }

    @AfterAll
    void close() {
        RenditionService.edges = oldEdges;
        RenditionService.methods = oldMethods;
        RenditionService.queue = oldQueue;
        fixture.close();
    }

    @BeforeEach
    void mvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
        installed.clear();
        queued.clear();
    }

    protected static String bearer(String t) {
        return "Bearer " + t;
    }

    protected JsonNode json(MvcResult r) throws Exception {
        return JSON.readTree(r.getResponse().getContentAsString());
    }

    protected String document(String token, String title) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/objects").header("Authorization", bearer(token))
                .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"document\",\"title\":\"" + title + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        return json(r).get("guid").asString();
    }

    protected static MockPart part(String name, String fileName, String mime, String text) {
        MockPart p = new MockPart(name, fileName, text.getBytes(StandardCharsets.UTF_8));
        p.getHeaders().setContentType(MediaType.parseMediaType(mime));
        return p;
    }

    /** A document with an uploaded text file of five bytes; returns the content id. */
    protected long uploadedText(String token) throws Exception {
        return uploadedText(token, document(token, "renditions"));
    }

    protected long uploadedText(String token, String guid) throws Exception {
        MvcResult up = mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/objects/" + guid + "/contents")
                .part(part("file", "note.txt", "text/plain", "hello")).header("Authorization", bearer(token))).andExpect(status().isCreated()).andReturn();
        return json(up).get("id").asLong();
    }

    /** Gives the document a template ACL that lets the realm only read it (the owner too). */
    protected void makeReadOnly(String guid) throws Exception {
        String acl = "ro-" + java.util.UUID.randomUUID();
        mvc.perform(post("/api/v1/acls").header("Authorization", bearer(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + acl + "\",\"template\":true,\"entries\":[{\"accessor\":\"world\",\"level\":\"READ\"}]}"))
                .andExpect(status().isCreated());
        mvc.perform(put("/api/v1/objects/" + guid + "/acl").header("Authorization", bearer(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"acl\":\"" + acl + "\"}")).andExpect(status().isOk());
    }

    /** Runs the queued jobs (and the retries of steps that waited for an earlier one) until none is left. */
    protected void runQueue() {
        for (int pass = 0; pass < 6 && !queued.isEmpty(); pass++) {
            List<TransformJobParameters> todo = new ArrayList<>(queued);
            queued.clear();
            for (TransformJobParameters j : todo) {
                DMSSession s = ApiTestSessions.open();
                try {
                    RenditionService.Outcome o = RenditionService.execute(s, j);
                    if (!o.done()) {
                        queued.add(j);
                    }
                } finally {
                    s.close();
                }
            }
        }
    }
}
