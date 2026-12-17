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

import com.hitorro.dms.api.DmsApiProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DmsOidcProvisionerTest {
    @Test
    void nameComesFromPreferredUsernameThenEmailThenSubject() {
        assertEquals("chris", DmsOidcProvisioner.deriveName("Chris", "x@example.test", "s"));
        assertEquals("x.y", DmsOidcProvisioner.deriveName(null, "X.Y@example.test", "s"));
        assertEquals("oidc-abc", DmsOidcProvisioner.deriveName(" ", null, "oidc|abc"));
        assertEquals("user", DmsOidcProvisioner.deriveName(null, null, null));
        assertEquals("a-b", DmsOidcProvisioner.deriveName("a b", null, null));
    }

    @Test
    void adminEmailsMatchCaseInsensitively() {
        DmsApiProperties.Provisioning p = new DmsApiProperties.Provisioning();
        p.setAdminEmails(List.of("Boss@Example.test"));
        DmsOidcProvisioner provisioner = new DmsOidcProvisioner(p);
        assertTrue(provisioner.isAdminEmail("boss@example.TEST"));
        assertFalse(provisioner.isAdminEmail("other@example.test"));
        assertFalse(provisioner.isAdminEmail(null));
        assertFalse(provisioner.enabled());
    }

    @Test
    void adminRolesMatchOnlyConfiguredRoles() {
        DmsApiProperties.Provisioning p = new DmsApiProperties.Provisioning();
        DmsOidcProvisioner provisioner = new DmsOidcProvisioner(p);
        assertFalse(provisioner.isAdminRole(List.of("admin")), "no admin roles configured: nobody");
        p.setAdminRoles(List.of("admin"));
        assertTrue(provisioner.isAdminRole(List.of("viewer", "Admin")));
        assertFalse(provisioner.isAdminRole(List.of("viewer", "administrator")));
        assertFalse(provisioner.isAdminRole(null));
        assertFalse(provisioner.isAdmin(null, List.of("viewer")));
    }

    @Test
    void defaultsAreOffAndLeastPrivilege() {
        DmsApiProperties.Provisioning p = new DmsApiProperties().getOidc().getProvisioning();
        assertFalse(p.isEnabled());
        assertEquals(List.of("user"), p.getDefaultRoles());
        assertTrue(p.getAdminEmails().isEmpty());
        assertTrue(p.getAdminRoles().isEmpty());
        assertFalse(new DmsApiProperties().getOidc().isTrustEmail());
    }
}
