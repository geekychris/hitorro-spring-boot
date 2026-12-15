package com.hitorro.dms.api;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** HITORRO-87 rework: with springdoc.api-docs.path=/api-docs and an application catch-all chain that requires auth (like the example app), the spec is still readable. */
@SpringJUnitWebConfig(ApiTestConfiguration.class)
@org.springframework.test.context.TestPropertySource(properties = "springdoc.api-docs.path=/api-docs")
@Import({DmsApiOpenApiConfiguration.class, SpecEndpointCompetingChainTest.HostSecurity.class})
@ImportAutoConfiguration({org.springdoc.core.configuration.SpringDocConfiguration.class,
        org.springdoc.core.properties.SpringDocConfigProperties.class,
        org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration.class,
        org.springdoc.core.configuration.SpringDocSpecPropertiesConfiguration.class,
        org.springdoc.webmvc.core.configuration.MultipleOpenApiSupportConfiguration.class})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SpecEndpointCompetingChainTest {
    /** a host application that authenticates everything its own chain covers, as the example app does */
    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    static class HostSecurity {
        @org.springframework.context.annotation.Bean
        @org.springframework.core.annotation.Order(200)
        org.springframework.security.web.SecurityFilterChain host(org.springframework.security.config.annotation.web.builders.HttpSecurity http) throws Exception {
            http.authorizeHttpRequests(a -> a.anyRequest().authenticated());
            return http.build();
        }
    }

    private final ApiFixture fixture = new ApiFixture();
    @Autowired
    WebApplicationContext context;
    private MockMvc mvc;

    @BeforeAll
    void database() throws Exception {
        fixture.open(java.nio.file.Files.createTempDirectory("dms-api-spec"));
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
    void specIsReadableWithAToken() throws Exception {
        mvc.perform(get("/api-docs/dms-v1").header("Authorization", "Bearer " + fixture.aliceToken))
                .andExpect(status().isOk());
    }

    @Test
    void specIsReadableWithoutOne() throws Exception {
        mvc.perform(get("/api-docs/dms-v1")).andExpect(status().isOk());
    }
}
