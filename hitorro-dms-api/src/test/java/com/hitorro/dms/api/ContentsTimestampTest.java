package com.hitorro.dms.api;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockPart;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** HITORRO-87: the contents listing must carry a full timestamp, not the date at midnight. */
@SpringJUnitWebConfig(ApiTestConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ContentsTimestampTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final ApiFixture fixture = new ApiFixture();
    @Autowired
    WebApplicationContext context;
    private MockMvc mvc;

    @BeforeAll
    void database() throws Exception {
        fixture.open(java.nio.file.Files.createTempDirectory("dms-api-ts"));
    }

    @AfterAll
    void close() {
        fixture.close();
    }

    @BeforeEach
    void mvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    @Test
    void contentsListReturnsAFullTimestampNotJustTheDate() throws Exception {
        String auth = "Bearer " + fixture.aliceToken;
        String guid = JSON.readTree(mvc.perform(post("/api/v1/objects").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"document\",\"title\":\"ts\",\"note\":\"n\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("guid").asString();
        MockPart p = new MockPart("file", "a.txt", "hello".getBytes(StandardCharsets.UTF_8));
        p.getHeaders().setContentType(MediaType.TEXT_PLAIN);
        Instant before = Instant.now();
        mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/objects/" + guid + "/contents").part(p).header("Authorization", auth))
                .andExpect(status().isCreated());
        JsonNode list = JSON.readTree(mvc.perform(get("/api/v1/objects/" + guid + "/contents").header("Authorization", auth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        String created = list.get(0).get("created").asString();
        Instant at = Instant.parse(created);
        long off = Math.abs(Duration.between(before, at).toMinutes());
        assertTrue(off < 5, "created should be the upload time (full timestamp), but was " + created + " (" + off + " min from upload)");
    }
}
