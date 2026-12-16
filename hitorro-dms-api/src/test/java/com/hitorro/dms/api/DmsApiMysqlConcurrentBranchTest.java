package com.hitorro.dms.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hitorro.spring.autoconfigure.dms.DmsDataSourceIsolationPostProcessor;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.ResultSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * HITORRO-83: on MySQL (default REPEATABLE READ) two concurrent branch creations through the API get distinct numbers,
 * and a Spring-created Hikari pool gets READ COMMITTED from the DMS post-processor. Needs Docker; skipped without it.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringJUnitWebConfig(ApiTestConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DmsApiMysqlConcurrentBranchTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private MySQLContainer mysql;
    private HikariDataSource pool;
    private final ApiFixture fixture = new ApiFixture();
    @Autowired
    WebApplicationContext context;
    private MockMvc mvc;

    @BeforeAll
    void database() throws Exception {
        mysql = new MySQLContainer("mysql:8.4");
        mysql.start();
        // the DMS runs on a Hikari pool Spring-style: only the post-processor sets its isolation
        pool = new HikariDataSource();
        pool.setJdbcUrl(mysql.getJdbcUrl());
        pool.setUsername(mysql.getUsername());
        pool.setPassword(mysql.getPassword());
        pool.setMaximumPoolSize(8);
        if (!Boolean.getBoolean("dms.test.skipIsolationDefault")) {
            new DmsDataSourceIsolationPostProcessor().postProcessBeforeInitialization(pool, "dataSource");
        }
        fixture.open(Files.createTempDirectory("dms-api-store"), null, null, null, pool);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    @AfterAll
    void close() {
        // stop the container even when setup failed part way (fixture.close() throws if the fixture never opened)
        try {
            fixture.close();
        } finally {
            try {
                if (pool != null) {
                    pool.close();
                }
            } finally {
                if (mysql != null) {
                    mysql.stop();
                }
            }
        }
    }

    @Test
    void springHikariPoolRunsAtReadCommitted() throws Exception {
        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl(mysql.getJdbcUrl());
        ds.setUsername(mysql.getUsername());
        ds.setPassword(mysql.getPassword());
        new DmsDataSourceIsolationPostProcessor().postProcessBeforeInitialization(ds, "dataSource");
        try (ds; Connection c = ds.getConnection(); ResultSet rs = c.createStatement().executeQuery("SELECT @@transaction_isolation")) {
            assertTrue(rs.next());
            assertEquals("READ-COMMITTED", rs.getString(1));
        }
    }

    @Test
    void concurrentBranchCreationsGetDistinctNumbers() throws Exception {
        String auth = "Bearer " + fixture.aliceToken;
        String guid = JSON.readTree(mvc.perform(post("/api/v1/objects").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"document\",\"title\":\"Branchy\",\"note\":\"n\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("guid").asString();
        int n = 4;
        ExecutorService executor = Executors.newFixedThreadPool(n);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<String>> results = new java.util.ArrayList<>();
            for (int i = 0; i < n; i++) {
                results.add(executor.submit((Callable<String>) () -> {
                    go.await();
                    return mvc.perform(post("/api/v1/objects/" + guid + "/versions").header("Authorization", auth)
                                    .contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"branch\"}"))
                            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
                }));
            }
            go.countDown();
            java.util.Set<String> labels = new java.util.HashSet<>();
            java.util.Set<String> guids = new java.util.HashSet<>();
            for (Future<String> f : results) {
                JsonNode v = JSON.readTree(f.get());
                labels.add(v.get("versionLabel").asString());
                guids.add(v.get("guid").asString());
            }
            assertEquals(n, guids.size(), "each branch is its own version");
            assertEquals(n, labels.size(), "each branch has a distinct number: " + labels);
            assertNotEquals(0, labels.size());
        } finally {
            executor.shutdownNow();
        }
    }
}
