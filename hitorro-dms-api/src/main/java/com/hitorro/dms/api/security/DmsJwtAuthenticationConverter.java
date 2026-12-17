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

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Turns a verified JWT into a {@link DmsAuthentication}: the subject, or the verified e-mail address, picks the DMS
 * user. A token for nobody the DMS knows becomes an authentication without authorities (403, not 401: the token is
 * fine, the person has no account).
 */
public class DmsJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {
    private final DmsUserMapper mapper;

    public DmsJwtAuthenticationConverter(DmsUserMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        String email = jwt.getClaimAsString("email");
        Object v = jwt.getClaims().get("email_verified");
        boolean verified = Boolean.TRUE.equals(v) || "true".equals(v) || mapper.trustEmail();
        return mapper.map(jwt.getSubject(), email, verified, jwt.getClaimAsString("preferred_username"), roles(jwt))
                .map(p -> (AbstractAuthenticationToken) DmsAuthentication.of(p, "jwt"))
                .orElseGet(() -> DmsAuthentication.unmapped("jwt"));
    }

    /** The roles claim as a list: a JSON array, or one string of space or comma separated roles. */
    private java.util.List<String> roles(Jwt jwt) {
        Object c = jwt.getClaims().get(mapper.rolesClaim());
        java.util.List<String> out = new java.util.ArrayList<>();
        if (c instanceof java.util.Collection<?> list) {
            for (Object o : list) {
                if (o instanceof String r) {
                    out.add(r);
                }
            }
        } else if (c instanceof String one) {
            for (String r : one.trim().split("[,\\s]+")) {
                if (!r.isEmpty()) {
                    out.add(r);
                }
            }
        }
        return out;
    }
}
