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
package com.hitorro.dms.api.security;

import com.hitorro.basedms.security.DMSPrincipal;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The result of authenticating a request: who the DMS principal is. A valid token that maps to no DMS user is still
 * authenticated, but carries no {@link #UserAuthority}, so the API answers 403 for it.
 */
public class DmsAuthentication extends AbstractAuthenticationToken {
    private static final long serialVersionUID = 1L;
    /** Held by every authentication that maps to a DMS user. */
    public static final String UserAuthority = "DMS_USER";

    private final transient DMSPrincipal principal;
    private final String credentialsKind;

    private DmsAuthentication(DMSPrincipal principal, String credentialsKind, Collection<? extends GrantedAuthority> authorities) {
        super(authorities);
        this.principal = principal;
        this.credentialsKind = credentialsKind;
        setAuthenticated(true);
    }

    /** A token that maps to this DMS user. */
    public static DmsAuthentication of(DMSPrincipal principal, String credentialsKind) {
        List<GrantedAuthority> a = new ArrayList<>();
        a.add(new SimpleGrantedAuthority(UserAuthority));
        for (String role : principal.roles()) {
            a.add(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase(java.util.Locale.ROOT)));
        }
        return new DmsAuthentication(principal, credentialsKind, a);
    }

    /** A valid token for nobody the DMS knows. */
    public static DmsAuthentication unmapped(String credentialsKind) {
        return new DmsAuthentication(null, credentialsKind, List.of());
    }

    /** The DMS principal, or null for an unmapped token. */
    public DMSPrincipal dmsPrincipal() {
        return principal;
    }

    public boolean isMapped() {
        return principal != null;
    }

    /** "api-token" or "jwt". */
    public String credentialsKind() {
        return credentialsKind;
    }

    @Override
    public Object getCredentials() {
        return "";
    }

    @Override
    public Object getPrincipal() {
        return principal == null ? "unmapped" : principal.userName();
    }
}
