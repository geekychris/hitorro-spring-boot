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

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the DMS REST API ({@code hitorro.dms.api.*}).
 */
@ConfigurationProperties(prefix = "hitorro.dms.api")
public class DmsApiProperties {
    /** Turns the API on. Off by default: the module adds a security filter chain and endpoints. */
    private boolean enabled = false;
    /** Largest page a list request may ask for. */
    private int maxPageSize = 200;
    /** Page size when a list request gives none. */
    private int defaultPageSize = 50;

    /** OIDC sign-in (single sign-on); everything in it is off unless configured. */
    private final Oidc oidc = new Oidc();

    /** Full-text and attribute search ({@code GET /api/v1/search}). */
    private final Search search = new Search();

    public Search getSearch() {
        return search;
    }

    public Oidc getOidc() {
        return oidc;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getMaxPageSize() {
        return maxPageSize;
    }

    public void setMaxPageSize(int maxPageSize) {
        this.maxPageSize = maxPageSize;
    }

    public int getDefaultPageSize() {
        return defaultPageSize;
    }

    public void setDefaultPageSize(int defaultPageSize) {
        this.defaultPageSize = defaultPageSize;
    }

    /** {@code hitorro.dms.api.search.*}: the search index. */
    public static class Search {
        /**
         * Directory of the Lucene index. Empty: the index is kept in memory and is empty after every restart (run
         * {@code POST /api/v1/admin/search/reindex} or set {@link #autoBootstrap}). Set it in production; after the
         * first start, or after an upgrade from a version without search, run the admin re-index once.
         */
        private java.nio.file.Path indexPath;
        /** Most candidates the index proposes for one search (best first); the database then checks each against the caller's access. */
        private int maxCandidates = 5000;
        /** Build the index from the database in the background at start-up when it is empty. */
        private boolean autoBootstrap = false;

        public java.nio.file.Path getIndexPath() {
            return indexPath;
        }

        public void setIndexPath(java.nio.file.Path indexPath) {
            this.indexPath = indexPath;
        }

        public int getMaxCandidates() {
            return maxCandidates;
        }

        public void setMaxCandidates(int maxCandidates) {
            this.maxCandidates = maxCandidates;
        }

        public boolean isAutoBootstrap() {
            return autoBootstrap;
        }

        public void setAutoBootstrap(boolean autoBootstrap) {
            this.autoBootstrap = autoBootstrap;
        }
    }

    /** {@code hitorro.dms.api.oidc.*}: how JWTs of the site's identity provider are verified and mapped to users. */
    public static class Oidc {
        /**
         * Issuer of the identity provider (for example {@code https://auth.hitorro.com}). When set, and the host
         * application declares no {@code JwtDecoder} of its own, the API verifies JWTs against this issuer's keys.
         * One issuer only: {@code User.oidcSubject} is not scoped by issuer.
         */
        private String issuerUri;
        /**
         * Audience (the client id, for example {@code dms}) a JWT must carry. Required with {@link #issuerUri}: the
         * API refuses to start without it, so a token the issuer made for another application is never accepted.
         */
        private String audience;
        /**
         * Treat the token's {@code email} as verified even without {@code email_verified=true}. Only for an issuer whose
         * addresses are set by its administrators, not by the people themselves (cloud-stack Access: a site admin sets
         * a person's address, and the provider sends no {@code email_verified}). A verified address links a first
         * sign-in to the existing user with that address and counts for {@code provisioning.admin-emails}.
         */
        private boolean trustEmail = false;
        /**
         * Where this server reaches the issuer when not at the issuer URL itself (for example the site proxy's LAN
         * address and port, {@code https://auth.hitorro.com:8443}): discovery and the JWKS are read there. The tokens'
         * {@code iss} must still be {@link #issuerUri}. Empty: the issuer URL.
         */
        private String backchannelUrl;

        public String getBackchannelUrl() {
            return backchannelUrl;
        }

        public void setBackchannelUrl(String backchannelUrl) {
            this.backchannelUrl = backchannelUrl;
        }
        /** Claim holding the person's roles in this application (cloud-stack Access: {@code roles}). */
        private String rolesClaim = "roles";
        /**
         * Lifetime of the DMS session token {@code POST /api/v1/session} issues for a verified sign-in (the web UI
         * exchanges the short-lived ID token for it).
         */
        private java.time.Duration sessionTtl = java.time.Duration.ofHours(8);
        private final Provisioning provisioning = new Provisioning();

        public boolean isTrustEmail() {
            return trustEmail;
        }

        public void setTrustEmail(boolean trustEmail) {
            this.trustEmail = trustEmail;
        }

        public String getRolesClaim() {
            return rolesClaim;
        }

        public void setRolesClaim(String rolesClaim) {
            this.rolesClaim = rolesClaim;
        }

        public java.time.Duration getSessionTtl() {
            return sessionTtl;
        }

        public void setSessionTtl(java.time.Duration sessionTtl) {
            this.sessionTtl = sessionTtl;
        }

        public String getIssuerUri() {
            return issuerUri;
        }

        public void setIssuerUri(String issuerUri) {
            this.issuerUri = issuerUri;
        }

        public String getAudience() {
            return audience;
        }

        public void setAudience(String audience) {
            this.audience = audience;
        }

        public Provisioning getProvisioning() {
            return provisioning;
        }
    }

    /** {@code hitorro.dms.api.oidc.provisioning.*}: creating a DMS user on the first verified sign-in. */
    public static class Provisioning {
        /**
         * Create a user for a person the DMS does not know yet (keyed by the token's subject). Off by default. Turn it
         * on only for an issuer that gives this audience's tokens to people granted the application (cloud-stack
         * Access does: no grant, no token).
         */
        private boolean enabled = false;
        /** Roles of a created user. */
        private java.util.List<String> defaultRoles = new java.util.ArrayList<>(java.util.List.of("user"));
        /** Verified e-mail addresses (case-insensitive) that get the admin role. Roles are only ever added. */
        private java.util.List<String> adminEmails = new java.util.ArrayList<>();
        /**
         * Roles in the token's roles claim that get the DMS admin role (cloud-stack Access: {@code admin}, which site
         * admins and people granted the app's admin role carry). Roles are only ever added.
         */
        private java.util.List<String> adminRoles = new java.util.ArrayList<>();

        public java.util.List<String> getAdminRoles() {
            return adminRoles;
        }

        public void setAdminRoles(java.util.List<String> adminRoles) {
            this.adminRoles = adminRoles;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public java.util.List<String> getDefaultRoles() {
            return defaultRoles;
        }

        public void setDefaultRoles(java.util.List<String> defaultRoles) {
            this.defaultRoles = defaultRoles;
        }

        public java.util.List<String> getAdminEmails() {
            return adminEmails;
        }

        public void setAdminEmails(java.util.List<String> adminEmails) {
            this.adminEmails = adminEmails;
        }
    }
}
