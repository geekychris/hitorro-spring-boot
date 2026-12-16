package com.hitorro.dms.api;

import org.junit.jupiter.api.extension.RegisterExtension;

/** The transformations API on PostgreSQL (TEST_DATABASE_URL or a container); skipped with neither. */
class TransformationsApiPostgresTest extends TransformationsApiTest {
    @RegisterExtension
    static final PostgresTestDatabase DB = new PostgresTestDatabase();

    @Override
    protected void openDatabase() throws Exception {
        fixture.open(storeDir, DB.getJdbcUrl(), DB.getUsername(), DB.getPassword());
    }
}
