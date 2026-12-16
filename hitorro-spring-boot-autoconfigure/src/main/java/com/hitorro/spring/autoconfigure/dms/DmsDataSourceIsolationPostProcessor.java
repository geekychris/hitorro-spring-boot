package com.hitorro.spring.autoconfigure.dms;

import com.zaxxer.hikari.HikariDataSource;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;

/**
 * HITORRO-83: DMS phase 2 takes a row lock and then re-reads rows other sessions committed. On MySQL/MariaDB's default
 * REPEATABLE READ those reads are stale. Hibernate's hibernate.connection.isolation does not apply to a DataSource
 * Hibernate did not create, so default the Spring-created Hikari pool to READ COMMITTED when the app set no level.
 * An explicit transaction-isolation (spring.datasource.hikari.transaction-isolation) is never overridden.
 * Only MySQL and MariaDB URLs are touched: PostgreSQL and H2 already default to READ COMMITTED.
 */
public class DmsDataSourceIsolationPostProcessor implements BeanPostProcessor {

    static final String READ_COMMITTED = "TRANSACTION_READ_COMMITTED";
    private static final Logger logger = LoggerFactory.getLogger(DmsDataSourceIsolationPostProcessor.class);
    private final AtomicBoolean logged = new AtomicBoolean();

    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) {
        if (bean instanceof HikariDataSource ds && ds.getTransactionIsolation() == null && isMySqlFamily(ds.getJdbcUrl())) {
            ds.setTransactionIsolation(READ_COMMITTED);
            if (logged.compareAndSet(false, true)) {
                logger.info("DMS: DataSource '{}' had no transaction isolation; set {} (MySQL/MariaDB default of "
                        + "REPEATABLE READ gives stale reads in DMS phase 2). Set "
                        + "spring.datasource.hikari.transaction-isolation to override.", beanName, READ_COMMITTED);
            }
        }
        return bean;
    }

    static boolean isMySqlFamily(String url) {
        return url != null && (url.startsWith("jdbc:mysql:") || url.startsWith("jdbc:mariadb:"));
    }
}
