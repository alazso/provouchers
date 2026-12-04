package so.alaz.provouchers.storage;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Runs the storage scenarios against MySQL, MariaDB, and PostgreSQL in Docker containers, skipped
 * when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class StorageMigrationMatrixTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4");

    @Container
    private static final MariaDBContainer<?> MARIADB = new MariaDBContainer<>("mariadb:11.4");

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void mysqlMigratesAndRoundTrips() throws Exception {
        StorageScenario.migrateAndRoundTrip(StorageConfig.mysql(
            MYSQL.getHost(), MYSQL.getFirstMappedPort(), MYSQL.getDatabaseName(),
            MYSQL.getUsername(), MYSQL.getPassword(), SslMode.PREFER, 3, "test-mysql"));
    }

    @Test
    void mariadbMigratesAndRoundTrips() throws Exception {
        StorageScenario.migrateAndRoundTrip(StorageConfig.mariadb(
            MARIADB.getHost(), MARIADB.getFirstMappedPort(), MARIADB.getDatabaseName(),
            MARIADB.getUsername(), MARIADB.getPassword(), SslMode.PREFER, 3, "test-mariadb"));
    }

    @Test
    void postgresMigratesAndRoundTrips() throws Exception {
        StorageScenario.migrateAndRoundTrip(StorageConfig.postgres(
            POSTGRES.getHost(), POSTGRES.getFirstMappedPort(), POSTGRES.getDatabaseName(),
            POSTGRES.getUsername(), POSTGRES.getPassword(), SslMode.PREFER, 3, "test-postgres"));
    }

    @Test
    void mysqlStashDeliversClaimsAndRestoresExactly() throws Exception {
        StashStorageScenario.deliverClaimAndRestore(StorageConfig.mysql(
            MYSQL.getHost(), MYSQL.getFirstMappedPort(), MYSQL.getDatabaseName(),
            MYSQL.getUsername(), MYSQL.getPassword(), SslMode.PREFER, 3, "test-mysql-stash"));
    }

    @Test
    void mariadbStashDeliversClaimsAndRestoresExactly() throws Exception {
        StashStorageScenario.deliverClaimAndRestore(StorageConfig.mariadb(
            MARIADB.getHost(), MARIADB.getFirstMappedPort(), MARIADB.getDatabaseName(),
            MARIADB.getUsername(), MARIADB.getPassword(), SslMode.PREFER, 3, "test-mariadb-stash"));
    }

    @Test
    void postgresStashDeliversClaimsAndRestoresExactly() throws Exception {
        StashStorageScenario.deliverClaimAndRestore(StorageConfig.postgres(
            POSTGRES.getHost(), POSTGRES.getFirstMappedPort(), POSTGRES.getDatabaseName(),
            POSTGRES.getUsername(), POSTGRES.getPassword(), SslMode.PREFER, 3, "test-postgres-stash"));
    }

    @Test
    void mysqlReservesUsesAtomically() throws Exception {
        UseReservationScenario.runShared(StorageConfig.mysql(
            MYSQL.getHost(), MYSQL.getFirstMappedPort(), MYSQL.getDatabaseName(),
            MYSQL.getUsername(), MYSQL.getPassword(), SslMode.PREFER, 3, "test-mysql-uses"));
    }

    @Test
    void mariadbReservesUsesAtomically() throws Exception {
        UseReservationScenario.runShared(StorageConfig.mariadb(
            MARIADB.getHost(), MARIADB.getFirstMappedPort(), MARIADB.getDatabaseName(),
            MARIADB.getUsername(), MARIADB.getPassword(), SslMode.PREFER, 3, "test-mariadb-uses"));
    }

    @Test
    void postgresReservesUsesAtomically() throws Exception {
        UseReservationScenario.runShared(StorageConfig.postgres(
            POSTGRES.getHost(), POSTGRES.getFirstMappedPort(), POSTGRES.getDatabaseName(),
            POSTGRES.getUsername(), POSTGRES.getPassword(), SslMode.PREFER, 3, "test-postgres-uses"));
    }

    @Test
    void postgresFirstUseDuringClearKeepsTotalsConsistent() throws Exception {
        UseReservationScenario.firstUseDuringClearKeepsTotalsConsistent(StorageConfig.postgres(
            POSTGRES.getHost(), POSTGRES.getFirstMappedPort(), POSTGRES.getDatabaseName(),
            POSTGRES.getUsername(), POSTGRES.getPassword(), SslMode.PREFER, 4, "test-postgres-clear-race"));
    }

    @Test
    void postgresFirstUseDuringClearWithoutATotalKeepsTotalsConsistent() throws Exception {
        UseReservationScenario.firstUseDuringClearWithoutATotalKeepsTotalsConsistent(StorageConfig.postgres(
            POSTGRES.getHost(), POSTGRES.getFirstMappedPort(), POSTGRES.getDatabaseName(),
            POSTGRES.getUsername(), POSTGRES.getPassword(), SslMode.PREFER, 4, "test-postgres-clear-race-no-total"));
    }
}
