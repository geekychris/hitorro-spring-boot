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

import com.hitorro.base.objects.User;
import com.hitorro.basedms.security.DMSPrincipal;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.util.core.string.StringUtil;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Maps an OIDC identity to a DMS {@link User}: first by the OIDC subject, then by e-mail address, and only when the
 * provider says the address is verified (an unverified address could take over somebody else's account). The first
 * match by e-mail binds the subject to the user, so the e-mail address is not needed afterwards. A user is created only when a provisioner is enabled.
 */
public class DmsUserMapper {
    private final DmsSessions sessions;

    private final DmsOidcProvisioner provisioner;

    public DmsUserMapper(DmsSessions sessions) {
        this(sessions, null);
    }

    /** With a provisioner that is enabled, a verified person nobody knows yet gets a user (see {@link DmsOidcProvisioner}). */
    public DmsUserMapper(DmsSessions sessions, DmsOidcProvisioner provisioner) {
        this.sessions = sessions;
        this.provisioner = provisioner;
    }

    public Optional<DMSPrincipal> map(String subject, String email, boolean emailVerified) {
        return map(subject, email, emailVerified, null);
    }

    public Optional<DMSPrincipal> map(String subject, String email, boolean emailVerified, String preferredUsername) {
        if (StringUtil.nullOrEmptyString(subject)) {
            return Optional.empty();
        }
        DMSSession s = sessions.open();
        try {
            User user = firstUser(s, "where oidcSubject = :a", subject);
            if (user == null && emailVerified && !StringUtil.nullOrEmptyString(email)) {
                // addresses are compared as given by the provider, case-insensitively
                user = firstUser(s, "where lower(_emailAddress) = :a", email.toLowerCase(java.util.Locale.ROOT));
                if (user != null) {
                    if (user.getOidcSubject() != null && !user.getOidcSubject().equals(subject)) {
                        // that user is bound to another identity: never rebind
                        return Optional.empty();
                    }
                    user.setOidcSubject(subject);
                    s.saveOrUpdate(user);
                    s.commit();
                }
            }
            boolean provisioning = provisioner != null && provisioner.enabled() && emailVerified
                    && !StringUtil.nullOrEmptyString(email);
            if (user == null && provisioning) {
                user = provisioner.create(s, subject, email, preferredUsername);
                if (user != null && !subject.equals(user.getOidcSubject())) {
                    return Optional.empty();
                }
            } else if (user != null && provisioning && user.isActive()) {
                provisioner.grantAdminIfListed(s, user, email);
            }
            if (user == null || !user.isActive()) {
                return Optional.empty();
            }
            return Optional.of(DMSPrincipal.of(user));
        } finally {
            sessions.close(s);
        }
    }

    /** The one user the constraint finds; none when it finds none or more than one. */
    private static User firstUser(DMSSession s, String constraint, String value) {
        List<User> found = s.findAll(User.class, constraint, Map.of("a", value));
        return found.size() == 1 ? found.get(0) : null;
    }
}
