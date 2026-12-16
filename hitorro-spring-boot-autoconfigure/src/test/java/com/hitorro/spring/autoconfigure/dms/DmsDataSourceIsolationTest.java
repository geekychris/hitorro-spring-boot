package com.hitorro.spring.autoconfigure.dms;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * HITORRO-83: a Spring-created Hikari DataSource on MySQL must default to READ COMMITTED when the DMS is enabled,
 * because Hibernate's hibernate.connection.isolation does not apply to a DataSource it did not create.
 */
class DmsDataSourceIsolationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DMSAutoConfiguration.class))
            .withBean("dataSource", HikariDataSource.class, () -> {
                HikariDataSource ds = new HikariDataSource();
                ds.setJdbcUrl("jdbc:mysql://localhost:3306/none");
                return ds;
            });

    @Test
    void mysqlHikariDefaultsToReadCommittedWhenDmsEnabled() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx.getBean(HikariDataSource.class).getTransactionIsolation())
                    .isEqualTo("TRANSACTION_READ_COMMITTED");
        });
    }
}
