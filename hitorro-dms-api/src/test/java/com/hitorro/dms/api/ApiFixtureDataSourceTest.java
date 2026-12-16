package com.hitorro.dms.api;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;

/** HITORRO-83: the fixture can run the DMS on a caller-owned pool (as the MySQL test does); smoke-checked on H2. */
class ApiFixtureDataSourceTest {
    @Test
    void fixtureRunsOnACallerOwnedHikariPool() throws Exception {
        ApiFixture fixture = new ApiFixture();
        try (HikariDataSource ds = new HikariDataSource()) {
            ds.setJdbcUrl("jdbc:h2:mem:fixtureds;DB_CLOSE_DELAY=-1");
            ds.setUsername("sa");
            ds.setPassword("");
            fixture.open(Files.createTempDirectory("dms-api-ds"), null, null, null, ds);
            assertNotNull(fixture.aliceToken);
        } finally {
            fixture.close();
        }
    }
}
