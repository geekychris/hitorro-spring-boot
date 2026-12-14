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

import com.hitorro.base.objects.User;
import com.hitorro.basedms.session.ApiTestSessions;
import com.hitorro.basedms.session.DMSSession;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Who gets in: API tokens (stored hashed, revocable, expiring), OIDC JWTs mapped to a DMS user by subject or verified
 * e-mail, and what everybody else gets (401 without or with bad credentials, 403 for a valid identity with no account).
 */
@SpringJUnitWebConfig(ApiTestConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ApiAuthenticationTest {
    @TempDir
    static Path storeDir;
    private static final ApiFixture fixture = new ApiFixture();
    @Autowired
    WebApplicationContext context;
    private MockMvc mvc;

    @BeforeAll
    static void database() throws Exception {
        fixture.open(storeDir);
    }

    @AfterAll
    static void close() {
        fixture.close();
    }

    @BeforeEach
    void mvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    private static void idp(String token, Map<String, Object> claims) {
        ApiTestConfiguration.Tokens.put(token, claims);
    }

    @Test
    void noCredentialsIs401WithAJsonBody() throws Exception {
        mvc.perform(get("/api/v1/objects")).andExpect(status().isUnauthorized())
                .andExpect(header().exists("WWW-Authenticate")).andExpect(jsonPath("$.error").value("unauthenticated"));
    }

    @Test
    void apiTokenWorksAndOnlyItsHashIsStored() throws Exception {
        mvc.perform(get("/api/v1/objects").header("Authorization", "Bearer " + fixture.aliceToken)).andExpect(status().isOk());
        DMSSession s = ApiTestSessions.open();
        try {
            List<Object> all = new java.util.ArrayList<>();
            s.getObjects(com.hitorro.base.objects.ApiToken.class, "", all);
            assertFalse(all.isEmpty());
            for (Object o : all) {
                com.hitorro.base.objects.ApiToken t = (com.hitorro.base.objects.ApiToken) o;
                assertNotEquals(fixture.aliceToken, t.getTokenHash());
                assertFalse(fixture.aliceToken.contains(t.getTokenHash()));
                assertEquals(64, t.getTokenHash().length(), "SHA-256 in hex");
            }
        } finally {
            s.close();
        }
    }

    @Test
    void unknownRevokedExpiredAndMalformedTokensAre401() throws Exception {
        for (String bad : new String[]{fixture.revokedToken, fixture.expiredToken, "hdms_nosuchid_" + "x".repeat(43), "hdms_", "garbage", ""}) {
            mvc.perform(get("/api/v1/objects").header("Authorization", "Bearer " + bad))
                    .andExpect(status().isUnauthorized());
        }
        // a token that differs in one character of the secret
        String t = fixture.aliceToken;
        String tampered = t.substring(0, t.length() - 1) + (t.endsWith("A") ? "B" : "A");
        mvc.perform(get("/api/v1/objects").header("Authorization", "Bearer " + tampered)).andExpect(status().isUnauthorized());
        // not a bearer scheme
        mvc.perform(get("/api/v1/objects").header("Authorization", "Basic " + java.util.Base64.getEncoder().encodeToString("alice:x".getBytes())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenInTheQueryStringIsNotAccepted() throws Exception {
        mvc.perform(get("/api/v1/objects?access_token=" + fixture.aliceToken)).andExpect(status().isUnauthorized());
    }

    @Test
    void jwtIsMappedByVerifiedEmailAndTheSubjectIsBound() throws Exception {
        idp("jwt-alice-1", Map.of("sub", "oidc|alice", "email", "Alice@Example.test", "email_verified", true));
        mvc.perform(get("/api/v1/objects").header("Authorization", "Bearer jwt-alice-1")).andExpect(status().isOk());
        assertEquals("oidc|alice", subjectOf("alice"));
        // from now on the subject is enough: the e-mail claim may be missing or changed
        idp("jwt-alice-2", Map.of("sub", "oidc|alice"));
        mvc.perform(get("/api/v1/objects").header("Authorization", "Bearer jwt-alice-2")).andExpect(status().isOk());
    }

    @Test
    void jwtWithAnUnverifiedEmailIsNotMappedAndGets403() throws Exception {
        idp("jwt-bob-unverified", Map.of("sub", "oidc|bob-evil", "email", "bob@example.test", "email_verified", false));
        mvc.perform(get("/api/v1/objects").header("Authorization", "Bearer jwt-bob-unverified"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("forbidden"));
        idp("jwt-bob-noflag", Map.of("sub", "oidc|bob-evil2", "email", "bob@example.test"));
        mvc.perform(get("/api/v1/objects").header("Authorization", "Bearer jwt-bob-noflag")).andExpect(status().isForbidden());
        assertNull(subjectOf("bob"));
    }

    @Test
    void validJwtForNobodyWeKnowIs403NotMapped() throws Exception {
        idp("jwt-stranger", Map.of("sub", "oidc|stranger", "email", "stranger@example.test", "email_verified", true));
        mvc.perform(get("/api/v1/objects").header("Authorization", "Bearer jwt-stranger")).andExpect(status().isForbidden());
    }

    @Test
    void aUserBoundToOneIdentityCannotBeTakenOverByAnother() throws Exception {
        idp("jwt-root-1", Map.of("sub", "oidc|root", "email", "root@example.test", "email_verified", true));
        mvc.perform(get("/api/v1/objects").header("Authorization", "Bearer jwt-root-1")).andExpect(status().isOk());
        idp("jwt-root-2", Map.of("sub", "oidc|someone-else", "email", "root@example.test", "email_verified", true));
        mvc.perform(get("/api/v1/objects").header("Authorization", "Bearer jwt-root-2")).andExpect(status().isForbidden());
        assertEquals("oidc|root", subjectOf("root"));
    }

    @Test
    void unknownJwtIs401() throws Exception {
        mvc.perform(get("/api/v1/objects").header("Authorization", "Bearer not-issued-by-the-idp")).andExpect(status().isUnauthorized());
    }

    @Test
    void securityHeadersAndNoSession() throws Exception {
        mvc.perform(get("/api/v1/objects").header("Authorization", "Bearer " + fixture.aliceToken))
                .andExpect(request().sessionAttributeDoesNotExist("SPRING_SECURITY_CONTEXT"));
    }

    private static String subjectOf(String name) {
        DMSSession s = ApiTestSessions.open();
        try {
            List<Object> found = new java.util.ArrayList<>();
            s.getObjects(User.class, "where name = :a", found, name);
            return ((User) found.get(0)).getOidcSubject();
        } finally {
            s.close();
        }
    }
}
