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

import com.hitorro.base.objects.*;
import com.hitorro.base.objects.ApiTestObjects;
import com.hitorro.basedms.session.ApiTestSessions;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.security.DmsSessions;
import org.hibernate.SessionFactory;

import java.nio.file.Path;
import java.util.Date;
import java.util.UUID;

/**
 * A database for the API tests: users in two realms, API tokens for them, a file store and the content types the upload
 * needs. Credentials are generated at run time.
 */
public final class ApiFixture {
    public static final Class<?>[] ENTITIES = {
            VersionableObject.class, Content.class, Container.class, Document.class, Folder.class,
            Post.class, Forum.class, Category.class, SubjectArea.class, Reference.class,
            RenditionDescriptor.class, PersistedSerializedObject.class, Client.class, ExtractedRelation.class,
            ContentType.class, User.class, Role.class, Permission.class, Store.class, Extension.class,
            DomainInfo.class, NamedLongEntry.class, RssFeedIn.class, ScheduledJob.class, ApiToken.class, Assembly.class,
    };

    /** What Hibernate maps: the typed entities and the plain support tables (ACLs, audit, formats, policies). */
    public static final Class<?>[] PERSISTED = java.util.stream.Stream.concat(java.util.Arrays.stream(ENTITIES),
            java.util.Arrays.stream(com.hitorro.basedms.db.SupportEntities.ALL)).toArray(Class<?>[]::new);

    public SessionFactory sessionFactory;
    public final DmsSessions sessions = new DmsSessions(ApiTestSessions::open);
    public String aliceToken;
    public String bobToken;
    public String adminToken;
    public String revokedToken;
    public String expiredToken;

    public void open(Path storeDir) throws Exception {
        open(storeDir, null, null, null);
    }

    /** a null url means an in-memory H2 database */
    public void open(Path storeDir, String url, String user, String password) throws Exception {
        open(storeDir, url, user, password, null);
    }

    /** a non-null dataSource is used instead of url/user/password (a Spring-style pool Hibernate does not own) */
    public void open(Path storeDir, String url, String user, String password, javax.sql.DataSource dataSource) throws Exception {
        com.hitorro.util.typesystem.TypeManager tm = com.hitorro.util.typesystem.TypeManager.getTypeManager();
        for (Class<?> c : ENTITIES) {
            tm.addTypeIfAbsent(c);
        }
        sessionFactory = dataSource != null
                ? ApiTestSessions.openDataSource(dataSource, PERSISTED)
                : url == null
                ? ApiTestSessions.openH2("dmsapi" + UUID.randomUUID().toString().replace("-", ""), PERSISTED)
                : ApiTestSessions.openJdbc(url, user, password, PERSISTED);
        resetNamedLongs();
        // a running application has its DMS services started: the triggers then assign guids and canonical guids
        BaseDMSService.s_initialized = true;
        resetStoreCache();
        DMSSession s = ApiTestSessions.open();
        Store store = new Store();
        store.setName("api-test");
        store.setStoreType("File");
        store.setRootPath("file:" + storeDir);
        store.setDefaultStore(true);
        s.persist(store);
        ContentType text = new ContentType();
        text.setMimeType("text/plain");
        text.setGuid(guid(text));
        s.persist(text);
        ContentType octet = new ContentType();
        octet.setMimeType("application/octet-stream");
        octet.setGuid(guid(octet));
        s.persist(octet);
        ContentType json = new ContentType();
        json.setMimeType("application/json");
        json.setGuid(guid(json));
        s.persist(json);
        s.commit();
        s.close();

        User alice = user("alice", "alice@example.test", "r1");
        User bob = user("bob", "bob@example.test", "r2");
        User root = user("root", "root@example.test", "r1");
        grantAdmin(root);
        aliceToken = token(alice, null, false);
        bobToken = token(bob, null, false);
        adminToken = token(root, null, false);
        revokedToken = token(alice, null, true);
        expiredToken = token(alice, new Date(System.currentTimeMillis() - 3_600_000L), false);
    }

    /**
     * basedms caches the stores for the whole JVM (StoreUtil) and has no reset: without this, the next test class
     * keeps the previous fixture's default store, whose directory is gone, and uploads fail with 503. Which class runs
     * first differs between file systems, so it passed on macOS and failed on Jenkins.
     */
    private static void resetStoreCache() {
        try {
            java.lang.reflect.Field f = com.hitorro.basedms.StoreUtil.class.getDeclaredField("s_storeCache");
            f.setAccessible(true);
            synchronized (com.hitorro.basedms.StoreUtil.class) {
                f.set(null, null);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot reset basedms' store cache", e);
        }
    }

    /**
     * The guid counters are kept for the whole JVM and remember that their row exists. When a class that makes many
     * objects uses up a block, the next block is read from the row of a database that has since been replaced and the
     * counter fails with a NullPointerException in whichever test comes next. Each fixture starts them over.
     */
    private static void resetNamedLongs() {
        try {
            java.lang.reflect.Field init = com.hitorro.basedms.NamedLong.class.getDeclaredField("isInitialized");
            init.setAccessible(true);
            for (com.hitorro.basedms.NamedLong nl : com.hitorro.basedms.NamedLong.getNamedLongs()) {
                synchronized (nl) {
                    init.setBoolean(nl, false);
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot reset basedms' named longs", e);
        }
    }

    private static String guid(Object o) {
        String code = com.hitorro.util.typesystem.TypeManager.getTypeManager().getTypeForClass(o.getClass()).getName();
        return code + ":" + UUID.randomUUID();
    }

    public void close() {
        BaseDMSService.s_initialized = false;
        resetStoreCache();
        sessionFactory.close();
    }

    private User user(String name, String email, String realm) {
        User u = new User();
        u.setName(name);
        u.setEmailAddress(email);
        ApiTestObjects.initRoot(u);
        DMSSession s = ApiTestSessions.open();
        s.persist(u);
        u.setRealm(realm);
        s.saveOrUpdate(u);
        s.commit();
        s.close();
        return u;
    }

    private void grantAdmin(User u) {
        DMSSession s = ApiTestSessions.open();
        Role r = new Role();
        r.setName("admin");
        ApiTestObjects.initRoot(r);
        s.persist(r);
        User loaded = (User) s.getSingleObjectById(User.class, u.getId());
        loaded.getRoles().add(r);
        s.saveOrUpdate(loaded);
        s.commit();
        s.close();
    }

    private String token(User u, Date expires, boolean revoke) {
        DMSSession s = ApiTestSessions.open();
        ApiToken.Created c = ApiToken.create(u, "test", expires);
        if (revoke) {
            c.token().revoke();
        }
        s.persist(c.token());
        s.commit();
        s.close();
        return c.rawToken();
    }
}
