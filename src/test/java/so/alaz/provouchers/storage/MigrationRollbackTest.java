package so.alaz.provouchers.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the migration runner does with its connection when a migration fails. */
class MigrationRollbackTest {

    @TempDir
    Path dir;

    @Test
    void discardsTheConnectionWithoutCommittingWhenTheRollbackFails() {
        FakeConnection fake = new FakeConnection(Set.of("rollback"));

        assertThatThrownBy(() -> failingRunner().applyPending(fake.connection, fake::discard))
            .hasMessage("Migration failed at version > 0")
            .satisfies(failure -> assertThat(failure.getSuppressed()).hasSize(1));

        assertThat(fake.calls).containsExactly("setAutoCommit(false)", "rollback", "discard");
    }

    @Test
    void restoresAutoCommitAfterRollingBackAFailedMigration() {
        FakeConnection fake = new FakeConnection(Set.of());

        assertThatThrownBy(() -> failingRunner().applyPending(fake.connection, fake::discard))
            .hasMessage("Migration failed at version > 0");

        assertThat(fake.calls).containsExactly("setAutoCommit(false)", "rollback", "setAutoCommit(true)");
    }

    @Test
    void keepsTheMigrationFailureWhenRestoringAutoCommitFails() {
        FakeConnection fake = new FakeConnection(Set.of("setAutoCommit(true)"));

        assertThatThrownBy(() -> failingRunner().applyPending(fake.connection, fake::discard))
            .hasMessage("Migration failed at version > 0")
            .satisfies(failure -> assertThat(failure.getSuppressed()).hasSize(1));
    }

    private MigrationRunner failingRunner() {
        return new StorageProvider(StorageConfig.sqlite(dir.resolve("data.db").toString())).migrations()
            .register(new Migration() {
                @Override
                public int version() {
                    return 1;
                }

                @Override
                public void up(Connection connection) throws SQLException {
                    throw new SQLException("migration failed", "42000");
                }
            });
    }

    /**
     * A connection in auto-commit mode at schema version 0 that records each transaction call and fails the calls
     * named in {@code failing}.
     */
    private static final class FakeConnection {
        private final List<String> calls = new ArrayList<>();
        private final Connection connection;

        FakeConnection(Set<String> failing) {
            connection = proxy(Connection.class, (method, args) -> {
                if (method.equals("getAutoCommit")) {
                    return true;
                }
                if (method.equals("createStatement")) {
                    return versionStatement();
                }
                String call = switch (method) {
                    case "setAutoCommit" -> "setAutoCommit(" + args[0] + ")";
                    case "commit", "rollback" -> method;
                    default -> throw new UnsupportedOperationException(method);
                };
                calls.add(call);
                if (failing.contains(call)) {
                    throw new SQLException(call + " failed", "08006");
                }
                return null;
            });
        }

        void discard(Connection discarded) {
            assertThat(discarded).isSameAs(connection);
            calls.add("discard");
        }

        private static Statement versionStatement() {
            return proxy(Statement.class, (method, args) -> switch (method) {
                case "executeQuery" -> versionRow();
                case "close" -> null;
                default -> throw new UnsupportedOperationException(method);
            });
        }

        private static ResultSet versionRow() {
            boolean[] read = {false};
            return proxy(ResultSet.class, (method, args) -> switch (method) {
                case "next" -> {
                    boolean present = !read[0];
                    read[0] = true;
                    yield present;
                }
                case "getInt" -> 0;
                case "close" -> null;
                default -> throw new UnsupportedOperationException(method);
            });
        }
    }

    @FunctionalInterface
    private interface Handler {
        Object handle(String method, Object[] args) throws Throwable;
    }

    private static <T> T proxy(Class<T> type, Handler handler) {
        return type.cast(Proxy.newProxyInstance(MigrationRollbackTest.class.getClassLoader(), new Class<?>[] {type},
            (instance, method, args) -> handler.handle(method.getName(), args)));
    }
}
