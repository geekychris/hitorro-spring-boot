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

import com.hitorro.dms.api.security.DmsSessions;
import com.hitorro.dms.api.v1.ApiExceptionHandler;
import com.hitorro.dms.api.v1.ContentsController;
import com.hitorro.dms.api.v1.FilingController;
import com.hitorro.dms.api.v1.FoldersController;
import com.hitorro.dms.api.v1.RenditionsController;
import com.hitorro.dms.api.v1.ObjectsController;
import com.hitorro.dms.api.v1.VersionsController;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** The API without Boot's auto-configuration: the controllers, the security chain and a fake identity provider. */
@Configuration
@EnableWebMvc
@EnableWebSecurity
@Import({DmsApiSecurityConfiguration.class, ObjectsController.class, VersionsController.class, ContentsController.class, FoldersController.class, FilingController.class, RenditionsController.class, com.hitorro.dms.api.v1.PrimaryContentController.class, com.hitorro.dms.api.v1.SearchController.class, com.hitorro.dms.api.v1.AdminFilesController.class, DmsSearchConfiguration.class,
        com.hitorro.dms.api.v1.AclController.class, com.hitorro.dms.api.v1.LabelsController.class, com.hitorro.dms.api.v1.AuditController.class,
        com.hitorro.dms.api.v1.ChildrenController.class, com.hitorro.dms.api.v1.StructureController.class,
        com.hitorro.dms.api.v1.AssembliesController.class, com.hitorro.dms.api.v1.LifecycleController.class,
        com.hitorro.dms.api.v1.ObjectAssembliesController.class, com.hitorro.dms.api.v1.TransformationsController.class,
        com.hitorro.dms.api.v1.SessionController.class,
        ApiExceptionHandler.class})
public class ApiTestConfiguration {
    /** the "identity provider": bearer string -> claims */
    public static final Map<String, Map<String, Object>> Tokens = new ConcurrentHashMap<>();

    @Bean
    DmsApiProperties dmsApiProperties() {
        return new DmsApiProperties();
    }

    /** tests switch provisioning on and off through the properties; the test database has no triggers to set guids */
    @Bean
    com.hitorro.dms.api.security.DmsOidcProvisioner dmsOidcProvisioner(DmsApiProperties properties) {
        return new com.hitorro.dms.api.security.DmsOidcProvisioner(properties.getOidc().getProvisioning(),
                o -> com.hitorro.base.objects.ApiTestObjects.initRoot((com.hitorro.base.objects.VersionableObject) o));
    }

    @Bean
    DmsSessions dmsSessions() {
        return new DmsSessions(com.hitorro.basedms.session.ApiTestSessions::open);
    }

    @Bean
    JwtDecoder jwtDecoder() {
        return token -> {
            Map<String, Object> claims = Tokens.get(token);
            if (claims == null) {
                throw new BadJwtException("unknown test token");
            }
            Map<String, Object> c = new HashMap<>(claims);
            return new Jwt(token, Instant.now(), Instant.now().plusSeconds(300), Map.of("alg", "none"), c);
        };
    }
}
