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

import io.swagger.v3.oas.annotations.Operation;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * operationIds are part of the contract: generated clients name their methods after them. springdoc would otherwise
 * derive them from method names and number repeats (create_3), so adding a controller renamed existing operations.
 * Every endpoint must declare {@code @Operation(operationId = "...")}, resource-first (listObjectAcl, createLabel).
 */
@SpringJUnitWebConfig(ApiTestConfiguration.class)
@Import(DmsApiOpenApiConfiguration.class)
@ImportAutoConfiguration({org.springdoc.core.configuration.SpringDocConfiguration.class,
        org.springdoc.core.properties.SpringDocConfigProperties.class,
        org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration.class,
        org.springdoc.core.configuration.SpringDocSpecPropertiesConfiguration.class,
        org.springdoc.webmvc.core.configuration.MultipleOpenApiSupportConfiguration.class})
class OperationIdsTest {
    private static final Pattern SpecId = Pattern.compile("^\\s*operationId:\\s*(\\S+)\\s*$", Pattern.MULTILINE);
    @Autowired
    WebApplicationContext context;

    /** every endpoint method of the v1 controllers, by "Class.method" */
    private List<Method> endpoints() {
        List<Method> methods = new ArrayList<>();
        for (Object bean : context.getBeansWithAnnotation(RestController.class).values()) {
            Class<?> c = ClassUtils.getUserClass(bean);
            if (!c.getPackageName().equals("com.hitorro.dms.api.v1")) {
                continue;
            }
            for (Method m : c.getDeclaredMethods()) {
                if (AnnotatedElementUtils.hasAnnotation(m, RequestMapping.class)) {
                    methods.add(m);
                }
            }
        }
        assertFalse(methods.isEmpty(), "found the controllers");
        return methods;
    }

    private List<String> specIds() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
        String yaml = mvc.perform(get("/v3/api-docs.yaml/" + DmsApiOpenApiConfiguration.Group)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        if (yaml.isBlank()) {
            yaml = mvc.perform(get("/v3/api-docs.yaml")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        }
        List<String> ids = new ArrayList<>();
        Matcher m = SpecId.matcher(yaml);
        while (m.find()) {
            ids.add(m.group(1));
        }
        assertFalse(ids.isEmpty(), "the spec has operations");
        return ids;
    }

    private List<String> declaredIds() {
        List<String> ids = new ArrayList<>();
        for (Method m : endpoints()) {
            Operation op = m.getAnnotation(Operation.class);
            if (op != null && !op.operationId().isBlank()) {
                ids.add(op.operationId());
            }
        }
        return ids;
    }

    @Test
    void everyEndpointHasAnExplicitOperationId() throws Exception {
        List<String> missing = new ArrayList<>();
        for (Method m : endpoints()) {
            Operation op = m.getAnnotation(Operation.class);
            if (op == null || op.operationId().isBlank()) {
                missing.add(m.getDeclaringClass().getSimpleName() + "." + m.getName());
            }
        }
        assertTrue(missing.isEmpty(), "add @Operation(operationId = \"resourceVerb\") to: " + missing);
    }

    @Test
    void operationIdsAreUnique() throws Exception {
        assertEquals(new HashSet<>(declaredIds()).size(), declaredIds().size(), "declared ids are unique: " + declaredIds());
        List<String> spec = specIds();
        assertEquals(new HashSet<>(spec).size(), spec.size(), "spec ids are unique: " + spec);
    }

    @Test
    void searchOperationsAreInTheSpecAndDeclared() throws Exception {
        assertTrue(specIds().containsAll(List.of("searchObjects", "reindexSearch", "sweepOrphanFiles")), "spec: " + specIds());
        assertTrue(declaredIds().containsAll(List.of("searchObjects", "reindexSearch", "sweepOrphanFiles")), "declared: " + declaredIds());
    }

    @Test
    void noGeneratedSuffix() throws Exception {
        for (String id : specIds()) {
            assertFalse(id.matches(".*_\\d+$"), "springdoc-numbered operationId: " + id);
        }
    }

    /**
     * springdoc merges the JSON and the multipart POST /versions/checkin into one operation (the first, checkinObject),
     * so the second id is declared but never in the spec. Splitting them is a separate change.
     */
    private static final Set<String> MergedByTheGenerator = Set.of("checkinObjectWithContent");

    @Test
    void specIdsEqualDeclaredIds() throws Exception {
        Set<String> spec = new HashSet<>(specIds());
        Set<String> declared = new HashSet<>(declaredIds());
        declared.removeAll(MergedByTheGenerator);
        assertEquals(declared, spec, "every spec id is one that a controller declares, and none is missing");
    }
}
