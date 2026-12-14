package com.hitorro.spring.autoconfigure.dms;

import com.hitorro.base.objects.ApiTestObjects;
import com.hitorro.base.objects.User;
import com.hitorro.base.objects.BaseDMSService;
import com.hitorro.basedms.auth.PasswordHasher;
import com.hitorro.basedms.session.ApiTestSessions;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.ApiFixture;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.mock.env.MockEnvironment;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The starter's DMS initialisation runs the same reversible password migration as HibernateService: legacy
 * plaintext is hashed and kept, and erased only when dms.security.erasePlaintextPasswords=true.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StartupPasswordMigrationTest {
    private SessionFactory sf;

    @BeforeAll
    void open() {
        com.hitorro.util.typesystem.TypeManager tm = com.hitorro.util.typesystem.TypeManager.getTypeManager();
        for (Class<?> c : ApiFixture.ENTITIES) {
            tm.addTypeIfAbsent(c);
        }
        sf = ApiTestSessions.openH2("startupmigration" + UUID.randomUUID().toString().replace("-", ""), ApiFixture.SESSION_ENTITIES);
        BaseDMSService.s_initialized = true;
    }

    @AfterAll
    void close() {
        BaseDMSService.s_initialized = false;
        sf.close();
    }

    private long legacyUser(String plaintext) {
        User u = new User();
        u.setName("user-" + UUID.randomUUID());
        ApiTestObjects.initRoot(u);
        DMSSession s = ApiTestSessions.open();
        s.persist(u);
        s.commit();
        s.close();
        long id = u.getId();
        sf.inSession(h -> h.doWork(c -> {
            try (var ps = c.prepareStatement("update user_t set password = ? where system_id = ?")) {
                ps.setString(1, plaintext);
                ps.setLong(2, id);
                ps.executeUpdate();
            }
        }));
        return id;
    }

    private String[] row(long id) {
        String[] out = new String[2];
        sf.inSession(h -> h.doWork(c -> {
            try (var ps = c.prepareStatement("select password, passwordHash from user_t where system_id = ?")) {
                ps.setLong(1, id);
                try (var rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    out[0] = rs.getString(1);
                    out[1] = rs.getString(2);
                }
            }
        }));
        return out;
    }

    @Test
    void hashesAndKeepsThePlaintextByDefault() {
        String pw = "pw-" + UUID.randomUUID();
        long id = legacyUser(pw);
        DMSAutoConfiguration.migratePasswords(sf, new MockEnvironment());
        String[] r = row(id);
        assertEquals(pw, r[0]);
        assertTrue(PasswordHasher.get().matches(pw, r[1]));
    }

    @Test
    void erasesOnlyWhenTheSpringPropertyIsOn() {
        String pw = "pw-" + UUID.randomUUID();
        long id = legacyUser(pw);
        DMSAutoConfiguration.migratePasswords(sf,
                new MockEnvironment().withProperty("dms.security.erasePlaintextPasswords", "false"));
        assertEquals(pw, row(id)[0]);
        DMSAutoConfiguration.migratePasswords(sf,
                new MockEnvironment().withProperty("dms.security.erasePlaintextPasswords", "true"));
        String[] r = row(id);
        assertNull(r[0]);
        assertTrue(PasswordHasher.get().matches(pw, r[1]));
    }
}
