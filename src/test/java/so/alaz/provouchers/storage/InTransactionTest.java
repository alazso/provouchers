package so.alaz.provouchers.storage;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Committing, rolling back and giving up a connection around one transaction. */
class InTransactionTest {

    @Test
    void commitsWhatTheBodyKeepsAndRestoresAutoCommit() throws SQLException {
        FakeConnection fake = new FakeConnection(Set.of());

        assertThat(VoucherStorage.inTransaction(fake.connection, fake::discard, () -> true)).isTrue();

        assertThat(fake.calls).containsExactly("setAutoCommit(false)", "commit", "setAutoCommit(true)");
    }

    @Test
    void rollsBackWhatTheBodyDropsAndRestoresAutoCommit() throws SQLException {
        FakeConnection fake = new FakeConnection(Set.of());

        assertThat(VoucherStorage.inTransaction(fake.connection, fake::discard, () -> false)).isFalse();

        assertThat(fake.calls).containsExactly("setAutoCommit(false)", "rollback", "setAutoCommit(true)");
    }

    @Test
    void discardsTheConnectionWithoutCommittingWhenTheRollbackFails() {
        FakeConnection fake = new FakeConnection(Set.of("rollback"));
        SQLException failure = new SQLException("deadlock", "40001");

        assertThatThrownBy(() -> VoucherStorage.inTransaction(fake.connection, fake::discard, () -> {
            throw failure;
        })).isSameAs(failure);

        assertThat(failure.getSuppressed()).hasSize(1);
        assertThat(fake.calls).containsExactly("setAutoCommit(false)", "rollback", "discard");
    }

    @Test
    void keepsTheBodysFailureWhenRestoringAutoCommitFails() {
        FakeConnection fake = new FakeConnection(Set.of("setAutoCommit(true)"));
        SQLException failure = new SQLException("deadlock", "40001");

        assertThatThrownBy(() -> VoucherStorage.inTransaction(fake.connection, fake::discard, () -> {
            throw failure;
        })).isSameAs(failure);

        assertThat(failure.getSuppressed()).hasSize(1);
        assertThat(fake.calls).containsExactly("setAutoCommit(false)", "rollback", "setAutoCommit(true)");
    }

    /**
     * A connection in auto-commit mode that records each transaction call and fails the calls named in
     * {@code failing}.
     */
    private static final class FakeConnection {
        private final List<String> calls = new ArrayList<>();
        private final Connection connection;

        FakeConnection(Set<String> failing) {
            connection = (Connection) Proxy.newProxyInstance(InTransactionTest.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    String call = switch (method.getName()) {
                        case "getAutoCommit" -> null;
                        case "setAutoCommit" -> "setAutoCommit(" + args[0] + ")";
                        case "commit", "rollback" -> method.getName();
                        default -> throw new UnsupportedOperationException(method.getName());
                    };
                    if (call == null) {
                        return true;
                    }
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
    }
}
