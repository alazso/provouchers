package so.alaz.provouchers.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The zero row a reservation inserts before its first use, when another writer inserts the same row first and
 * a concurrent clear can delete it again before the re-read.
 */
class UseRowRaceTest {

    private static final UUID PLAYER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    /** Each zero-row insert, with the table it reads and writes. */
    private enum Row {
        PLAYER("provouchers_code_uses") {
            @Override
            long ensure(Connection connection) throws SQLException {
                return VoucherStorage.ensurePlayerUses(connection, "code", PLAYER_ID);
            }
        },
        TOTAL("provouchers_use_totals") {
            @Override
            long ensure(Connection connection) throws SQLException {
                return VoucherStorage.ensureTotalUses(connection, "code");
            }
        };

        private final String table;

        Row(String table) {
            this.table = table;
        }

        abstract long ensure(Connection connection) throws SQLException;
    }

    @Test
    void recognisesADuplicateKey() {
        assertThat(VoucherStorage.duplicateKey(new SQLException("duplicate key", "23505"))).isTrue();
        assertThat(VoucherStorage.duplicateKey(new SQLException("Duplicate entry", "23000", 1062))).isTrue();
        assertThat(VoucherStorage.duplicateKey(
            new SQLException("wrapped", "HY000", new SQLException("duplicate key", "23505")))).isTrue();
    }

    @Test
    void leavesOtherFailuresAlone() {
        assertThat(VoucherStorage.duplicateKey(new SQLException("cannot be null", "23000", 1048))).isFalse();
        assertThat(VoucherStorage.duplicateKey(new SQLException("not-null violation", "23502"))).isFalse();
        assertThat(VoucherStorage.duplicateKey(new SQLException("deadlock", "40001"))).isFalse();
        assertThat(VoucherStorage.duplicateKey(new SQLException("no state"))).isFalse();
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void insertsAgainWhenAClearRemovedTheRowItCollidedWith(Row row) throws SQLException {
        FakeDatabase db = new FakeDatabase(row);
        db.reads(null, null, null);
        db.inserts(duplicate(), null);
        assertThat(row.ensure(db.connection())).isZero();
        assertThat(db.insertCount).hasValue(2);
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void returnsTheRowAnotherWriterInserted(Row row) throws SQLException {
        FakeDatabase db = new FakeDatabase(row);
        db.reads(null, 3L);
        db.inserts(duplicate());
        assertThat(row.ensure(db.connection())).isEqualTo(3L);
        assertThat(db.insertCount).hasValue(1);
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void rethrowsAFailureThatIsNotADuplicateKey(Row row) {
        FakeDatabase db = new FakeDatabase(row);
        db.reads(null, null);
        SQLException lost = new SQLException("connection lost", "08006");
        db.inserts(lost);
        assertThatThrownBy(() -> row.ensure(db.connection())).isSameAs(lost);
        assertThat(db.insertCount).hasValue(1);
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void givesUpAfterTheLastInsert(Row row) {
        FakeDatabase db = new FakeDatabase(row);
        db.alwaysAbsent = true;
        db.alwaysDuplicate = true;
        assertThatThrownBy(() -> row.ensure(db.connection()))
            .isInstanceOfSatisfying(SQLException.class, failure -> assertThat(failure.getSQLState()).isEqualTo("23505"));
        assertThat(db.insertCount).hasValue(32);
    }

    private static SQLException duplicate() {
        return new SQLException("duplicate key value violates unique constraint", "23505");
    }

    /**
     * A connection to one table that answers each {@code SELECT} with the next scripted row (or none) and each
     * {@code INSERT} with the next scripted outcome ({@code null} succeeds).
     */
    private static final class FakeDatabase {
        private final Row row;
        private final Deque<Object> reads = new ArrayDeque<>();
        private final Deque<Object> inserts = new ArrayDeque<>();
        private final AtomicInteger insertCount = new AtomicInteger();
        private boolean alwaysAbsent;
        private boolean alwaysDuplicate;

        FakeDatabase(Row row) {
            this.row = row;
        }

        void reads(Long... rows) {
            for (Long value : rows) {
                reads.add(value == null ? Absent.ROW : value);
            }
        }

        void inserts(SQLException... outcomes) {
            for (SQLException outcome : outcomes) {
                inserts.add(outcome == null ? Absent.ROW : outcome);
            }
        }

        Connection connection() {
            return proxy(Connection.class, (method, args) -> switch (method) {
                case "prepareStatement" -> statement((String) args[0]);
                case "close" -> null;
                default -> throw new UnsupportedOperationException(method);
            });
        }

        private PreparedStatement statement(String sql) {
            assertThat(sql).contains(row.table);
            return proxy(PreparedStatement.class, (method, args) -> switch (method) {
                case "setString", "setLong", "close" -> null;
                case "executeQuery" -> {
                    assertThat(sql).startsWith("SELECT");
                    Object value = alwaysAbsent ? Absent.ROW : reads.remove();
                    yield result(value == Absent.ROW ? null : (Long) value);
                }
                case "executeUpdate" -> {
                    assertThat(sql).startsWith("INSERT");
                    insertCount.incrementAndGet();
                    Object outcome = alwaysDuplicate ? duplicate() : inserts.remove();
                    if (outcome instanceof SQLException failure) {
                        throw failure;
                    }
                    yield 1;
                }
                default -> throw new UnsupportedOperationException(method);
            });
        }

        private static ResultSet result(Long value) {
            boolean[] consumed = {false};
            return proxy(ResultSet.class, (method, args) -> switch (method) {
                case "next" -> {
                    boolean present = value != null && !consumed[0];
                    consumed[0] = true;
                    yield present;
                }
                case "getInt" -> value.intValue();
                case "getLong" -> value;
                case "close" -> null;
                default -> throw new UnsupportedOperationException(method);
            });
        }
    }

    private enum Absent { ROW }

    @FunctionalInterface
    private interface Handler {
        Object handle(String method, Object[] args) throws Throwable;
    }

    private static <T> T proxy(Class<T> type, Handler handler) {
        return type.cast(Proxy.newProxyInstance(UseRowRaceTest.class.getClassLoader(), new Class<?>[] {type},
            (instance, method, args) -> handler.handle(method.getName(), args)));
    }
}
