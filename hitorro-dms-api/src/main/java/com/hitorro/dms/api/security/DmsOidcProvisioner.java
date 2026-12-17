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

import com.hitorro.base.objects.Role;
import com.hitorro.base.objects.User;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.DmsApiProperties;
import com.hitorro.util.core.string.StringUtil;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Creates the DMS user of a person on the first verified OIDC sign-in, and grants the admin role to configured
 * verified e-mail addresses. Only used when {@code hitorro.dms.api.oidc.provisioning.enabled} is set. Roles are only
 * ever added, never removed, so a configuration mistake cannot silently demote anybody.
 */
public class DmsOidcProvisioner {
    static final String AdminRole = "admin";

    private final DmsApiProperties.Provisioning settings;
    /** sets the identity fields (guid, canonical) of a new object; the DMS triggers do it in a running application */
    private final Consumer<Object> initializer;

    public DmsOidcProvisioner(DmsApiProperties.Provisioning settings) {
        this(settings, o -> {
        });
    }

    /** For tests, whose database has no triggers. */
    public DmsOidcProvisioner(DmsApiProperties.Provisioning settings, Consumer<Object> initializer) {
        this.settings = settings;
        this.initializer = initializer;
    }

    public boolean enabled() {
        return settings.isEnabled();
    }

    public boolean isAdminEmail(String email) {
        if (StringUtil.nullOrEmptyString(email)) {
            return false;
        }
        for (String a : settings.getAdminEmails()) {
            if (a != null && a.trim().equalsIgnoreCase(email.trim())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Creates and commits the user. Returns the existing user when a concurrent first sign-in of the same person won
     * the race, and null when the address already belongs to somebody (the person is refused, not duplicated).
     */
    public User create(DMSSession s, String subject, String email, String preferredUsername) {
        if (!findByEmail(s, email).isEmpty()) {
            return null;
        }
        String name = uniqueName(s, deriveName(preferredUsername, email, subject));
        User u = new User();
        u.setName(name);
        u.setDisplayName(StringUtil.nullOrEmptyString(preferredUsername) ? name : preferredUsername);
        u.setEmailAddress(email);
        u.setOidcSubject(subject);
        Set<Role> roles = new HashSet<>();
        for (String r : settings.getDefaultRoles()) {
            addRole(s, roles, r);
        }
        if (isAdminEmail(email)) {
            addRole(s, roles, AdminRole);
        }
        u.setRoles(roles);
        try {
            initializer.accept(u);
            s.persist(u);
            s.commit();
            return u;
        } catch (RuntimeException e) {
            // most likely the unique constraint: another request created the same person first
            s.rollback();
            List<User> found = s.findAll(User.class, "where oidcSubject = :a", Map.of("a", subject));
            if (found.size() == 1) {
                return found.get(0);
            }
            throw e;
        }
    }

    /** Adds the admin role to a user whose verified address is configured as an admin. Returns whether it changed. */
    public boolean grantAdminIfListed(DMSSession s, User user, String email) {
        if (!isAdminEmail(email) || user.hasRole(AdminRole)) {
            return false;
        }
        Set<Role> roles = new HashSet<>();
        if (user.getRoles() != null) {
            roles.addAll(user.getRoles());
        }
        addRole(s, roles, AdminRole);
        user.setRoles(roles);
        s.saveOrUpdate(user);
        s.commit();
        return true;
    }

    private void addRole(DMSSession s, Set<Role> roles, String name) {
        if (StringUtil.nullOrEmptyString(name)) {
            return;
        }
        Role role = Role.getRoleForName(s, name);
        if (role == null) {
            role = new Role();
            role.setName(name);
            initializer.accept(role);
            s.persist(role);
        }
        roles.add(role);
    }

    private static List<User> findByEmail(DMSSession s, String email) {
        return s.findAll(User.class, "where lower(_emailAddress) = :a", Map.of("a", email.toLowerCase(Locale.ROOT)));
    }

    /** preferred_username, else the part of the e-mail address before the @, else the subject; made safe for a name. */
    static String deriveName(String preferredUsername, String email, String subject) {
        String base = clean(preferredUsername);
        if (base.isEmpty() && email != null) {
            int at = email.indexOf('@');
            base = clean(at > 0 ? email.substring(0, at) : email);
        }
        if (base.isEmpty()) {
            base = clean(subject);
        }
        return base.isEmpty() ? "user" : base;
    }

    private static String clean(String v) {
        return v == null ? "" : v.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "-").replaceAll("^-+|-+$", "");
    }

    private static String uniqueName(DMSSession s, String base) {
        String name = base;
        for (int i = 2; !s.findAll(User.class, "where name = :a", Map.of("a", name)).isEmpty(); i++) {
            name = base + "-" + i;
        }
        return name;
    }
}
