package com.hitorro.spring.autoconfigure.dms;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class DmsDataSourceIsolationPostProcessorTest {

    private static HikariDataSource ds(String url, String isolation) {
        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl(url);
        if (isolation != null) {
            ds.setTransactionIsolation(isolation);
        }
        return ds;
    }

    private ApplicationContextRunner runner(String url, String isolation) {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DMSAutoConfiguration.class))
                .withBean("dataSource", HikariDataSource.class, () -> ds(url, isolation));
    }

    @Test
    void setsReadCommittedWhenUnsetOnMysqlAndMariaDb() {
        for (String url : new String[] {"jdbc:mysql://localhost/x", "jdbc:mariadb://localhost/x"}) {
            runner(url, null).run(ctx -> assertThat(ctx.getBean(HikariDataSource.class).getTransactionIsolation())
                    .isEqualTo("TRANSACTION_READ_COMMITTED"));
        }
    }

    @Test
    void leavesExplicitValueAlone() {
        runner("jdbc:mysql://localhost/x", "TRANSACTION_SERIALIZABLE")
                .run(ctx -> assertThat(ctx.getBean(HikariDataSource.class).getTransactionIsolation())
                        .isEqualTo("TRANSACTION_SERIALIZABLE"));
    }

    @Test
    void leavesOtherDatabasesAlone() {
        runner("jdbc:postgresql://localhost/x", null)
                .run(ctx -> assertThat(ctx.getBean(HikariDataSource.class).getTransactionIsolation()).isNull());
    }

    @Test
    void doesNothingWhenDmsDisabled() {
        runner("jdbc:mysql://localhost/x", null).withPropertyValues("hitorro.dms.enabled=false")
                .run(ctx -> assertThat(ctx.getBean(HikariDataSource.class).getTransactionIsolation()).isNull());
    }
}
