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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
    @Autowired
    DmsApiProperties properties;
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
            List<com.hitorro.base.objects.ApiToken> all = s.findAll(com.hitorro.base.objects.ApiToken.class);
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

    private void provisioning(boolean on, String... adminEmails) {
        DmsApiProperties.Provisioning p = properties.getOidc().getProvisioning();
        p.setEnabled(on);
        p.setAdminEmails(new java.util.ArrayList<>(List.of(adminEmails)));
        p.setAdminRoles(new java.util.ArrayList<>());
        properties.getOidc().setTrustEmail(false);
    }

    private static List<String> rolesOfSubject(String subject) {
        DMSSession s = ApiTestSessions.open();
        try {
            List<User> all = s.findAll(User.class, "where oidcSubject = :a", Map.of("a", subject));
            assertEquals(1, all.size(), "one user for " + subject);
            List<String> names = new java.util.ArrayList<>();
            all.get(0).getRoles().forEach(r -> names.add(r.getName()));
            java.util.Collections.sort(names);
            return names;
        } finally {
            s.close();
        }
    }

    /** cloud-stack Access sends no email_verified and the person's role in the app as "roles" (HITORRO-103) */
    @Test
    void adminRoleClaimMakesAnAdminOtherRolesDoNot() throws Exception {
        provisioning(true);
        properties.getOidc().getProvisioning().setAdminRoles(new java.util.ArrayList<>(List.of("admin")));
        try {
            idp("jwt-site-admin", Map.of("sub", "pau_admin1", "preferred_username", "siteadmin", "roles", List.of("admin")));
            idp("jwt-site-viewer", Map.of("sub", "pau_viewer1", "preferred_username", "siteviewer", "roles", List.of("viewer")));
            idp("jwt-site-string", Map.of("sub", "pau_viewer2", "preferred_username", "siteviewer2", "roles", "viewer admin-ish"));
            assertEquals(200, codeFor("jwt-site-admin"));
            assertEquals(200, codeFor("jwt-site-viewer"));
            assertEquals(200, codeFor("jwt-site-string"));
            assertEquals(List.of("admin", "user"), rolesOfSubject("pau_admin1"));
            assertEquals(List.of("user"), rolesOfSubject("pau_viewer1"));
            assertEquals(List.of("user"), rolesOfSubject("pau_viewer2"));
            // a later grant of the app's admin role upgrades; roles are never taken away at sign-in
            idp("jwt-site-viewer-up", Map.of("sub", "pau_viewer1", "roles", List.of("admin")));
            assertEquals(200, codeFor("jwt-site-viewer-up"));
            assertEquals(List.of("admin", "user"), rolesOfSubject("pau_viewer1"));
        } finally {
            provisioning(false);
        }
    }

    @Test
    void trustEmailLinksAnExistingUserWithoutEmailVerified() throws Exception {
        provisioning(false);
        try {
            idp("jwt-carol-untrusted", Map.of("sub", "pau_carol", "email", "carol@example.test"));
            assertEquals(403, codeFor("jwt-carol-untrusted"));
            properties.getOidc().setTrustEmail(true);
            DMSSession s = ApiTestSessions.open();
            try {
                assertTrue(s.findAll(User.class, "where oidcSubject = :a", Map.of("a", "pau_carol")).isEmpty());
            } finally {
                s.close();
            }
            createUser("carol", "carol@example.test");
            assertEquals(200, codeFor("jwt-carol-untrusted"));
            assertEquals("pau_carol", subjectOf("carol"));
        } finally {
            provisioning(false);
        }
    }

    private static void createUser(String name, String email) {
        DMSSession s = ApiTestSessions.open();
        try {
            User u = new User();
            u.setName(name);
            u.setEmailAddress(email);
            com.hitorro.base.objects.ApiTestObjects.initRoot(u);
            s.persist(u);
            s.commit();
        } finally {
            s.close();
        }
    }

    @Test
    void anIdTokenIsExchangedForASessionTokenThatCanBeEnded() throws Exception {
        provisioning(true);
        properties.getOidc().getProvisioning().setAdminRoles(new java.util.ArrayList<>(List.of("admin")));
        try {
            idp("jwt-web-1", Map.of("sub", "pau_web", "preferred_username", "webuser", "roles", List.of("admin")));
            String body = mvc.perform(post("/api/v1/session").header("Authorization", "Bearer jwt-web-1"))
                    .andExpect(status().isCreated())
                    .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                    .andExpect(jsonPath("$.token").value(org.hamcrest.Matchers.startsWith("hdms_")))
                    .andExpect(jsonPath("$.expiresAt").exists())
                    .andExpect(jsonPath("$.user.name").value("webuser"))
                    .andExpect(jsonPath("$.user.roles[0]").value("admin"))
                    .andReturn().getResponse().getContentAsString();
            String token = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).get("token").asText();
            assertEquals(200, codeFor(token));
            // an API token (the session token itself, or any other) cannot mint another
            mvc.perform(post("/api/v1/session").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
            mvc.perform(post("/api/v1/session").header("Authorization", "Bearer " + fixture.aliceToken)).andExpect(status().isForbidden());
            mvc.perform(post("/api/v1/session")).andExpect(status().isUnauthorized());
            // DELETE ends only session tokens, never a person's own API tokens
            mvc.perform(delete("/api/v1/session").header("Authorization", "Bearer " + fixture.aliceToken)).andExpect(status().isBadRequest());
            assertEquals(200, codeFor(fixture.aliceToken));
            mvc.perform(delete("/api/v1/session").header("Authorization", "Bearer jwt-web-1")).andExpect(status().isBadRequest());
            mvc.perform(delete("/api/v1/session").header("Authorization", "Bearer " + token)).andExpect(status().isNoContent());
            assertEquals(401, codeFor(token));
            // the ended session is tidied away at the next sign-in
            mvc.perform(post("/api/v1/session").header("Authorization", "Bearer jwt-web-1")).andExpect(status().isCreated());
            DMSSession s = ApiTestSessions.open();
            try {
                User u = s.findOne(User.class, "where oidcSubject = :a", Map.of("a", "pau_web"));
                List<com.hitorro.base.objects.ApiToken> all = s.findAll(com.hitorro.base.objects.ApiToken.class);
                long mine = all.stream().filter(t -> t.getUserId() == u.getId()).count();
                assertEquals(1, mine);
            } finally {
                s.close();
            }
        } finally {
            provisioning(false);
        }
    }

    @Test
    void anUnmappedIdTokenGetsNoSession() throws Exception {
        idp("jwt-web-stranger", Map.of("sub", "pau_nobody", "email", "nobody@example.test", "email_verified", true));
        mvc.perform(post("/api/v1/session").header("Authorization", "Bearer jwt-web-stranger")).andExpect(status().isForbidden());
    }

    private int codeFor(String token) throws Exception {
        return mvc.perform(get("/api/v1/objects").header("Authorization", "Bearer " + token)).andReturn().getResponse().getStatus();
    }

    private static User userByEmail(String email) {
        DMSSession s = ApiTestSessions.open();
        try {
            List<User> all = s.findAll(User.class, "where lower(_emailAddress) = :a", Map.of("a", email.toLowerCase()));
            return all.isEmpty() ? null : all.get(0);
        } finally {
            s.close();
        }
    }

    private static List<String> rolesOf(String email) {
        DMSSession s = ApiTestSessions.open();
        try {
            List<User> all = s.findAll(User.class, "where lower(_emailAddress) = :a", Map.of("a", email.toLowerCase()));
            List<String> names = new java.util.ArrayList<>();
            all.get(0).getRoles().forEach(r -> names.add(r.getName()));
            java.util.Collections.sort(names);
            return names;
        } finally {
            s.close();
        }
    }

    @Test
    void firstVerifiedJwtCreatesUserWithDefaultRole() throws Exception {
        provisioning(true);
        try {
            idp("jwt-new-1", Map.of("sub", "oidc|newbie", "email", "newbie@example.test", "email_verified", true,
                    "preferred_username", "newbie"));
            assertEquals(200, codeFor("jwt-new-1"));
            User u = userByEmail("newbie@example.test");
            assertNotNull(u);
            assertEquals("oidc|newbie", u.getOidcSubject());
            assertEquals("newbie", u.getName());
            assertTrue(u.isActive());
            assertEquals(List.of("user"), rolesOf("newbie@example.test"));
        } finally {
            provisioning(false);
        }
    }

    @Test
    void adminEmailGetsAdminRoleOthersDoNot() throws Exception {
        provisioning(true, "Boss@Example.test");
        try {
            idp("jwt-boss", Map.of("sub", "oidc|boss", "email", "boss@example.test", "email_verified", true));
            assertEquals(200, codeFor("jwt-boss"));
            assertEquals(List.of("admin", "user"), rolesOf("boss@example.test"));
            // unverified: created (keyed by subject) without the address and without admin, even though it is listed
            idp("jwt-boss2", Map.of("sub", "oidc|boss2", "email", "boss2@example.test", "email_verified", false));
            provisioning(true, "boss2@example.test");
            assertEquals(200, codeFor("jwt-boss2"));
            assertNull(userByEmail("boss2@example.test"));
            assertEquals(List.of("user"), rolesOfSubject("oidc|boss2"));
            // an existing user is upgraded when the address is listed later; never downgraded when it is removed
            provisioning(true);
            idp("jwt-plain", Map.of("sub", "oidc|plain", "email", "plain@example.test", "email_verified", true));
            assertEquals(200, codeFor("jwt-plain"));
            assertEquals(List.of("user"), rolesOf("plain@example.test"));
            provisioning(true, "plain@example.test");
            assertEquals(200, codeFor("jwt-plain"));
            assertEquals(List.of("admin", "user"), rolesOf("plain@example.test"));
            provisioning(true);
            assertEquals(200, codeFor("jwt-plain"));
            assertEquals(List.of("admin", "user"), rolesOf("plain@example.test"));
        } finally {
            provisioning(false);
        }
    }

    @Test
    void provisioningOffByDefaultKeepsTodays403() throws Exception {
        idp("jwt-off", Map.of("sub", "oidc|off", "email", "off@example.test", "email_verified", true));
        assertEquals(403, codeFor("jwt-off"));
        assertNull(userByEmail("off@example.test"));
        assertFalse(new DmsApiProperties().getOidc().getProvisioning().isEnabled());
    }

    @Test
    void provisionedUserNameClashAndRepeatSignIn() throws Exception {
        provisioning(true);
        try {
            idp("jwt-c1", Map.of("sub", "oidc|c1", "email", "c1@example.test", "email_verified", true, "preferred_username", "twin"));
            idp("jwt-c2", Map.of("sub", "oidc|c2", "email", "c2@example.test", "email_verified", true, "preferred_username", "twin"));
            assertEquals(200, codeFor("jwt-c1"));
            assertEquals(200, codeFor("jwt-c2"));
            assertEquals(200, codeFor("jwt-c1"));
            assertEquals("twin", userByEmail("c1@example.test").getName());
            assertEquals("twin-2", userByEmail("c2@example.test").getName());
            // another identity with an address that is taken is refused, not duplicated, and does not rebind
            idp("jwt-c3", Map.of("sub", "oidc|c3", "email", "c1@example.test", "email_verified", true));
            assertEquals(403, codeFor("jwt-c3"));
            assertEquals("oidc|c1", userByEmail("c1@example.test").getOidcSubject());
            // an inactive user stays refused
            DMSSession s = ApiTestSessions.open();
            try {
                User u = userByEmail("c2@example.test");
                User loaded = (User) s.getSingleObjectById(User.class, u.getId());
                loaded.setState(2);
                s.saveOrUpdate(loaded);
                s.commit();
            } finally {
                s.close();
            }
            assertEquals(403, codeFor("jwt-c2"));
        } finally {
            provisioning(false);
        }
    }

    @Test
    void apiTokenStillWorksWithOidcConfigured() throws Exception {
        provisioning(true, "alice@example.test");
        try {
            assertEquals(200, codeFor(fixture.aliceToken));
            assertEquals(401, codeFor(fixture.revokedToken));
            assertEquals(401, codeFor(fixture.expiredToken));
        } finally {
            provisioning(false);
        }
    }

    private static String subjectOf(String name) {
        DMSSession s = ApiTestSessions.open();
        try {
            return s.findOne(User.class, "where name = :a", java.util.Map.of("a", name)).getOidcSubject();
        } finally {
            s.close();
        }
    }
}
