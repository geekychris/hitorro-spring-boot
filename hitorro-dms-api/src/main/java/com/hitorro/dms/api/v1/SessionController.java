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
package com.hitorro.dms.api.v1;

import com.hitorro.base.objects.ApiToken;
import com.hitorro.base.objects.Role;
import com.hitorro.base.objects.User;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.DmsApiProperties;
import com.hitorro.dms.api.security.DmsAuthentication;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.ForbiddenException;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * A web session from a single sign-on (HITORRO-103). The site's ID tokens live minutes and come without a refresh
 * token, so the web UI exchanges a verified one for a DMS session token: an ordinary {@code hdms_} API token named
 * {@value #WebSignIn}, expiring after {@code hitorro.dms.api.oidc.session-ttl}. Only a JWT can make one (an API token
 * cannot mint another), and {@code DELETE} only ends session tokens, never a person's other API tokens.
 */
@RestController
@RequestMapping("/api/v1/session")
@Tag(name = "session")
public class SessionController {
    /** Name of the API tokens this controller issues. */
    public static final String WebSignIn = "web sign-in";

    private final ObjectProvider<DmsApiProperties> properties;

    public SessionController(ObjectProvider<DmsApiProperties> properties) {
        this.properties = properties;
    }

    public record SessionUserDto(String name, String displayName, List<String> roles) {
    }

    public record SessionDto(String token, Instant expiresAt, SessionUserDto user) {
    }

    @PostMapping
    @Operation(operationId = "createSession", summary = "Exchange a single sign-on ID token for a DMS session token",
            description = "The bearer must be a verified OIDC JWT (an API token gets 403). Returns an hdms_ token for the"
                    + " signed-in user that expires after the configured session lifetime, and who that user is.",
            responses = {@ApiResponse(responseCode = "201"),
                    @ApiResponse(responseCode = "403", description = "An API token, or a verified identity with no DMS account")})
    public ResponseEntity<SessionDto> create(HttpServletRequest request) {
        DmsAuthentication auth = current();
        if (!"jwt".equals(auth.credentialsKind())) {
            throw new ForbiddenException();
        }
        DMSSession session = DmsSessionFilter.session(request);
        User user = User.getUserForName(session, auth.dmsPrincipal().userName());
        if (user == null) {
            throw new ForbiddenException();
        }
        Date now = new Date();
        DmsApiProperties p = properties.getIfAvailable();
        Duration ttl = p == null ? Duration.ofHours(8) : p.getOidc().getSessionTtl();
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            ttl = Duration.ofHours(8);
        }
        // the person's ended web sessions are removed so they do not pile up (one is made per page load)
        for (ApiToken old : ApiToken.forUser(session, user.getId())) {
            if (WebSignIn.equals(old.getName()) && !old.isActive(now)) {
                session.delete(old);
            }
        }
        Date expires = new Date(now.getTime() + ttl.toMillis());
        ApiToken.Created created = ApiToken.create(user, WebSignIn, expires);
        session.persist(created.token());
        session.commit();
        List<String> roles = new ArrayList<>();
        if (user.getRoles() != null) {
            for (Role r : user.getRoles()) {
                roles.add(r.getName());
            }
        }
        roles.sort(null);
        String display = user.getDisplayName() == null || user.getDisplayName().isBlank() ? user.getName() : user.getDisplayName();
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(new SessionDto(created.rawToken(), expires.toInstant(), new SessionUserDto(user.getName(), display, roles)));
    }

    @DeleteMapping
    @Operation(operationId = "deleteSession", summary = "End the web session whose token is the bearer",
            description = "Revokes the presented session token. 400 for any other credential: API tokens are revoked with"
                    + " the token tools, and an ID token has no session.",
            responses = {@ApiResponse(responseCode = "204"), @ApiResponse(responseCode = "400", description = "Not a web session token")})
    public ResponseEntity<Void> delete(HttpServletRequest request) {
        DmsAuthentication auth = current();
        String raw = new DefaultBearerTokenResolver().resolve(request);
        if (!"api-token".equals(auth.credentialsKind()) || !ApiToken.looksLikeToken(raw)) {
            throw new BadRequestException("not a web session token");
        }
        DMSSession session = DmsSessionFilter.session(request);
        ApiToken token = ApiToken.findByRawToken(session, raw);
        if (token == null || !WebSignIn.equals(token.getName())) {
            throw new BadRequestException("not a web session token");
        }
        token.revoke();
        session.saveOrUpdate(token);
        session.commit();
        return ResponseEntity.noContent().build();
    }

    private static DmsAuthentication current() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (!(a instanceof DmsAuthentication d) || !d.isMapped()) {
            throw new ForbiddenException();
        }
        return d;
    }
}
