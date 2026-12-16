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
package com.hitorro.basedms.session;

import com.hitorro.basedms.db.HTIntegrator;
import com.hitorro.basedms.db.HibernateUtil;
import com.hitorro.util.typesystem.BaseSessionFactory;
import org.hibernate.SessionFactory;
import org.hibernate.boot.registry.BootstrapServiceRegistryBuilder;
import org.hibernate.cfg.Configuration;

import java.lang.reflect.Field;

/**
 * Test-only: an in-memory H2 database as the DMS default factory. DMSSession's constructor is package-private, hence
 * this class lives in the session package.
 */
public final class ApiTestSessions {
    private ApiTestSessions() {
    }

    public static SessionFactory openH2(String name, Class<?>... entities) {
        return openJdbc("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1", "sa", "", entities);
    }

    /** any JDBC database (the Testcontainers PostgreSQL variant of the API tests) as the DMS default factory */
    public static SessionFactory openJdbc(String url, String user, String password, Class<?>... entities) {
        return build(null, url, user, password, entities);
    }

    /**
     * A caller-owned DataSource (e.g. a Spring Hikari pool): Hibernate then does not own the connections, so its
     * hibernate.connection.isolation does not apply, as in a Spring application.
     */
    public static SessionFactory openDataSource(javax.sql.DataSource ds, Class<?>... entities) {
        return build(ds, null, null, null, entities);
    }

    private static SessionFactory build(javax.sql.DataSource ds, String url, String user, String password, Class<?>... entities) {
        Configuration cfg = new Configuration(new BootstrapServiceRegistryBuilder().applyIntegrator(new HTIntegrator()).build());
        if (ds != null) {
            cfg.getProperties().put("hibernate.connection.datasource", ds);
        } else {
            cfg.setProperty("hibernate.connection.url", url);
            cfg.setProperty("hibernate.connection.username", user);
            cfg.setProperty("hibernate.connection.password", password);
        }
        cfg.setProperty("hibernate.hbm2ddl.auto", "create-only");
        cfg.setProperty("hibernate.hbm2ddl.halt_on_error", "true");
        for (Class<?> c : entities) {
            cfg.addAnnotatedClass(c);
        }
        SessionFactory sf = cfg.buildSessionFactory();
        BaseSessionFactory.setFactory(new DMSSessionFactory());
        useAsDefault(sf);
        return sf;
    }

    public static SessionFactory useAsDefault(SessionFactory sf) {
        try {
            Field f = HibernateUtil.class.getDeclaredField("s_session");
            f.setAccessible(true);
            SessionFactory previous = (SessionFactory) f.get(null);
            f.set(null, sf);
            return previous;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    public static DMSSession open() {
        return new DMSSession(false);
    }
}
