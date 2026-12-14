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

import com.hitorro.base.objects.ApiToken;
import com.hitorro.base.objects.User;
import com.hitorro.basedms.security.DMSPrincipal;
import com.hitorro.basedms.session.DMSSession;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;

import java.util.Date;

/**
 * Authenticates {@code hdms_} API tokens: the SHA-256 of the presented token is looked up (only hashes are stored), and
 * the token must be neither revoked nor expired. An unknown, revoked or expired token is a 401.
 */
public class ApiTokenAuthenticationProvider implements AuthenticationProvider {
    private final DmsSessions sessions;

    public ApiTokenAuthenticationProvider(DmsSessions sessions) {
        this.sessions = sessions;
    }

    @Override
    public Authentication authenticate(Authentication authentication) throws AuthenticationException {
        String raw = ((BearerTokenAuthenticationToken) authentication).getToken();
        DMSSession s = sessions.open();
        try {
            ApiToken token = ApiToken.findByRawToken(s, raw);
            Date now = new Date();
            if (token == null || !token.isActive(now)) {
                throw invalid();
            }
            User user = (User) s.getSingleObjectById(User.class, token.getUserId());
            if (user == null || !user.isActive()) {
                throw invalid();
            }
            DMSPrincipal principal = DMSPrincipal.of(user);
            touch(s, token, now);
            return DmsAuthentication.of(principal, "api-token");
        } finally {
            sessions.close(s);
        }
    }

    /** Remember when a token was last used, at most once a minute so reads do not become writes. */
    private static void touch(DMSSession s, ApiToken token, Date now) {
        Date last = token.getLastUsedAt();
        if (last == null || now.getTime() - last.getTime() > 60_000L) {
            try {
                token.setLastUsedAt(now);
                s.saveOrUpdate(token);
                s.commit();
            } catch (RuntimeException e) {
                s.rollback();
            }
        }
    }

    private static OAuth2AuthenticationException invalid() {
        return new OAuth2AuthenticationException(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, "The token is not valid", null));
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return BearerTokenAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
