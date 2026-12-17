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

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The committed OpenAPI spec is the contract. This test generates the spec from the controllers and fails when the
 * committed file differs. To accept a change: {@code mvn test -Dtest=OpenApiSpecTest -Dhitorro.openapi.write=true},
 * then review and commit the diff.
 */
@SpringJUnitWebConfig(ApiTestConfiguration.class)
@Import(DmsApiOpenApiConfiguration.class)
@ImportAutoConfiguration({org.springdoc.core.configuration.SpringDocConfiguration.class,
        org.springdoc.core.properties.SpringDocConfigProperties.class,
        org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration.class,
        org.springdoc.core.configuration.SpringDocSpecPropertiesConfiguration.class,
        org.springdoc.webmvc.core.configuration.MultipleOpenApiSupportConfiguration.class})
class OpenApiSpecTest {
    private static final Path Committed = Path.of("openapi", "dms-v1.yaml");
    @Autowired
    WebApplicationContext context;

    private String generated() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
        String yaml = mvc.perform(get("/v3/api-docs.yaml/" + DmsApiOpenApiConfiguration.Group)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        if (yaml.isBlank()) {
            yaml = mvc.perform(get("/v3/api-docs.yaml")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        }
        return yaml.replace("\r\n", "\n");
    }

    @Test
    void committedSpecMatchesTheControllers() throws Exception {
        String generated = generated();
        assertTrue(generated.contains("/api/v1/objects/{guid}/versions"), "spec was generated: " + generated);
        if (Boolean.getBoolean("hitorro.openapi.write")) {
            Files.createDirectories(Committed.getParent());
            Files.writeString(Committed, generated, StandardCharsets.UTF_8);
        }
        assertTrue(Files.exists(Committed), "openapi/dms-v1.yaml is committed");
        assertEquals(Files.readString(Committed, StandardCharsets.UTF_8).replace("\r\n", "\n"), generated,
                "openapi/dms-v1.yaml is out of date: regenerate with -Dhitorro.openapi.write=true");
    }

    @Test
    void specDescribesTheContractTheTicketAsksFor() throws Exception {
        String y = generated();
        for (String path : new String[]{"/api/v1/objects/{guid}:", "/api/v1/objects:", "/api/v1/objects/{guid}/versions:",
                "/api/v1/objects/{guid}/contents:", "/api/v1/contents/{id}:"}) {
            assertTrue(y.contains(path), path);
        }
        assertTrue(y.contains("bearer"));
    }

    @Test
    void specDocumentsTheSearchEndpointAndItsSchemas() throws Exception {
        String y = generated();
        assertTrue(y.contains("/api/v1/search:"), "search path");
        assertTrue(y.contains("operationId: searchObjects"));
        assertTrue(y.contains("/api/v1/admin/search/reindex:"), "reindex path");
        assertTrue(y.contains("operationId: reindexSearch"));
        assertTrue(y.contains("/api/v1/admin/files/orphan-sweep") && y.contains("operationId: sweepOrphanFiles"));
        // springdoc leaves the component schemas out of the committed spec (dms-web supplies them): the responses name them
        for (String schema : new String[]{"#/components/schemas/SearchResultDto", "#/components/schemas/ReindexResultDto"}) {
            assertTrue(y.contains(schema), schema);
        }
        for (String param : new String[]{"name: q", "name: folder", "name: owner", "name: creator", "name: createdFrom", "name: createdTo",
                "name: modifiedFrom", "name: modifiedTo", "name: label", "name: mime", "name: format", "name: checkedOutBy", "name: sort"}) {
            assertTrue(y.contains(param), param);
        }
    }
}
