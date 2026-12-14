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

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The OpenAPI description of the API as its own group, {@code /v3/api-docs/dms-v1}, so a host application's other
 * endpoints do not leak into it. The committed copy is {@code openapi/dms-v1.yaml}; a test fails when they differ.
 */
@Configuration(proxyBeanMethods = false)
public class DmsApiOpenApiConfiguration {
    public static final String Group = "dms-v1";

    @Bean
    public GroupedOpenApi dmsV1OpenApi() {
        return GroupedOpenApi.builder().group(Group).pathsToMatch("/api/v1/**")
                .addOpenApiCustomizer(DmsApiOpenApiConfiguration::describe).build();
    }

    static void describe(OpenAPI api) {
        api.info(new Info().title("Hitorro DMS API").version("v1")
                .description("Objects, versions and contents of the Hitorro DMS. Authenticate with an OIDC access token or an hdms_ API token as a bearer token. "
                        + "An object that does not exist and one the caller may not see are both answered with 404."));
        api.components(new Components().addSecuritySchemes("bearer",
                new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").description("OIDC JWT or hdms_ API token")));
        api.addSecurityItem(new SecurityRequirement().addList("bearer"));
        // every operation can be refused for lack of (valid) credentials or of an account
        if (api.getPaths() != null) {
            api.getPaths().values().forEach(item -> item.readOperations().forEach(op -> {
                if (op.getResponses() == null) {
                    op.setResponses(new io.swagger.v3.oas.models.responses.ApiResponses());
                }
                op.getResponses().putIfAbsent("401", new io.swagger.v3.oas.models.responses.ApiResponse()
                        .description("No credentials, or a token that is invalid, expired or revoked"));
                op.getResponses().putIfAbsent("403", new io.swagger.v3.oas.models.responses.ApiResponse()
                        .description("A valid identity that has no DMS account, or may not do this"));
            }));
        }
    }
}
