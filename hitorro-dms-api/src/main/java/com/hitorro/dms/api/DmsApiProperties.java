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

    /** {@code hitorro.dms.api.oidc.*}: how JWTs of the site's identity provider are verified and mapped to users. */
    public static class Oidc {
        /**
         * Issuer of the identity provider (for example {@code https://auth.hitorro.com}). When set, and the host
         * application declares no {@code JwtDecoder} of its own, the API verifies JWTs against this issuer's keys.
         * One issuer only: {@code User.oidcSubject} is not scoped by issuer.
         */
        private String issuerUri;
        /** Audience (the client id, for example {@code dms}) a JWT must carry. Not checked when empty. */
        private String audience;
        private final Provisioning provisioning = new Provisioning();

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
        /** Create a user for a person the DMS does not know yet. Needs a verified e-mail address. Off by default. */
        private boolean enabled = false;
        /** Roles of a created user. */
        private java.util.List<String> defaultRoles = new java.util.ArrayList<>(java.util.List.of("user"));
        /** Verified e-mail addresses (case-insensitive) that get the admin role. Roles are only ever added. */
        private java.util.List<String> adminEmails = new java.util.ArrayList<>();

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
