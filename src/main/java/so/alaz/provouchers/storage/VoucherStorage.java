package so.alaz.provouchers.storage;

import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.stash.StashEntry;
import so.alaz.provouchers.stash.StashSource;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTransactionRollbackException;
import java.sql.Types;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Persistence gateway for ProVouchers over a {@link StorageProvider}, which owns the connection pool
 * and the migration runner. This class registers the migrations and runs the plain-JDBC queries.
 *
 * <p>The query methods block and must run off the main and region threads. Every statement must run
 * unchanged on SQLite, MySQL, MariaDB, and PostgreSQL.
 */
public final class VoucherStorage {

    /** A cap for {@link #reserveUses} that leaves the count unlimited. */
    public static final int UNCAPPED = -1;

    /** Attempts a use-count write makes while concurrent writers keep moving the count it read. */
    private static final int MAX_WRITE_ATTEMPTS = 32;

    /**
     * How many times a use-count write restarts after the database rolled it back. MySQL, MariaDB and
     * PostgreSQL break a deadlock by rolling one writer back and expect it to run again. Every use-count
     * writer of a key with a total row locks that row before a player's row, and a whole-key clear creates
     * the total row before it locks anything.
     */
    private static final int MAX_ROLLBACK_ATTEMPTS = 4;

    /** Characters the {@code code} column of the use-count tables holds. */
    private static final int MAX_KEY_LENGTH = 64;

    /** MySQL and MariaDB error {@code ER_DUP_ENTRY}. */
    private static final int MYSQL_DUPLICATE_ENTRY = 1062;

    /**
     * Delays before each retry of a failed open. Each is extended by random jitter of up to half its
     * length.
     */
    private static final List<Duration> OPEN_RETRY_DELAYS = List.of(
        Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4), Duration.ofSeconds(8));

    private final StorageProvider provider;
    private final List<Duration> openRetryDelays;

    /**
     * Set once every migration has applied, and cleared on shutdown. Queries are refused while it is
     * unset, so none runs against a partly migrated schema.
     */
    private volatile boolean ready;

    /** Set on shutdown; stops a pending retry of opening storage. */
    private volatile boolean closed;

    public VoucherStorage(StorageProvider provider) {
        this(provider, OPEN_RETRY_DELAYS);
    }

    /** Storage over {@code provider} that retries a failed open after each of {@code openRetryDelays}. */
    VoucherStorage(StorageProvider provider, List<Duration> openRetryDelays) {
        this.provider = provider;
        this.openRetryDelays = List.copyOf(openRetryDelays);
    }

    /**
     * Opens the pool and applies pending migrations, then admits queries. A failed attempt is retried
     * with backoff before the returned future fails; a retry skips any migration that another server
     * sharing the database has committed.
     */
    public CompletableFuture<Void> init() {
        provider.migrations()
            .register(new InitialSchema())
            .register(new CooldownSchema())
            .register(new UsedVoucherSchema())
            .register(new StashSchema())
            .register(new UseTotalsSchema());
        return open(0).thenApply(applied -> {
            ready = true;
            return null;
        });
    }

    /** One attempt to open the pool and apply pending migrations, retried until the delays run out. */
    private CompletableFuture<Integer> open(int failedAttempts) {
        return provider.init()
            .thenCompose(ignored -> provider.migrations().migrate())
            .handle((applied, error) -> {
                if (error == null) {
                    return CompletableFuture.completedFuture(applied);
                }
                if (closed || failedAttempts >= openRetryDelays.size()) {
                    return CompletableFuture.<Integer>failedFuture(error);
                }
                long delay = openRetryDelays.get(failedAttempts).toMillis();
                long jittered = delay + ThreadLocalRandom.current().nextLong(delay / 2 + 1);
                Executor later = CompletableFuture.delayedExecutor(jittered, TimeUnit.MILLISECONDS);
                return CompletableFuture.runAsync(() -> { }, later).thenCompose(ignored -> open(failedAttempts + 1));
            })
            .thenCompose(Function.identity());
    }

    /**
     * Stops any pending retry of opening storage and closes the pool. Queries are admitted until the
     * pool has closed, so work settling during disable still runs.
     */
    public CompletableFuture<Void> shutdown() {
        closed = true;
        return provider.shutdown().whenComplete((ignored, error) -> ready = false);
    }

    /**
     * Whether storage is open and fully migrated, so queries are admitted. Non-blocking. Stays
     * {@code false} when opening or a migration failed.
     */
    public boolean isReady() {
        return ready;
    }

    /** A pooled connection, refused with an {@link SQLException} until storage is ready. */
    private Connection connection() throws SQLException {
        if (!ready) {
            throw new SQLException("ProVouchers storage is not ready: it is still opening, failed to open, "
                + "or has shut down");
        }
        return provider.dataSource().getConnection();
    }

    /** A write that runs against storage and may be restarted after a rollback. */
    @FunctionalInterface
    interface Write<T> {
        T run() throws SQLException;
    }

    /**
     * Runs a write, restarting it when the database rolled the transaction back to break a deadlock. Each
     * attempt takes a fresh connection, since the rolled back transaction released its locks. The pause
     * between attempts is randomized, so two writers that collided do not collide again immediately.
     */
    <T> T retryOnRollback(Write<T> write) throws SQLException {
        for (int attempt = 1; ; attempt++) {
            try {
                return write.run();
            } catch (SQLException ex) {
                if (attempt >= MAX_ROLLBACK_ATTEMPTS || !rolledBack(ex)) {
                    throw ex;
                }
                pauseBeforeRetry(attempt);
            }
        }
    }

    /**
     * Whether the database rolled a transaction back for a deadlock or a serialization failure. SQL state
     * class 40 covers both ({@code 40001} on MySQL and MariaDB, {@code 40P01} on PostgreSQL), and a driver may
     * wrap it, so the causes are checked too.
     */
    static boolean rolledBack(SQLException ex) {
        for (Throwable error = ex; error != null; error = error.getCause()) {
            if (error instanceof SQLTransactionRollbackException) {
                return true;
            }
            if (error instanceof SQLException sql) {
                String state = sql.getSQLState();
                if (state != null && state.startsWith("40")) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether a statement failed because another row already holds its primary or unique key: SQL state
     * {@code 23505} on PostgreSQL, or {@code 23000} with error code {@value #MYSQL_DUPLICATE_ENTRY} on MySQL
     * and MariaDB, which share {@code 23000} across every integrity violation. A driver may wrap it, so the
     * causes are checked too. The SQLite driver sets no SQL state, so this is {@code false} there.
     */
    static boolean duplicateKey(SQLException ex) {
        for (Throwable error = ex; error != null; error = error.getCause()) {
            if (error instanceof SQLException sql) {
                String state = sql.getSQLState();
                if ("23505".equals(state) || ("23000".equals(state) && sql.getErrorCode() == MYSQL_DUPLICATE_ENTRY)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void pauseBeforeRetry(int attempt) throws SQLException {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(5L * attempt, 20L * attempt + 1));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new SQLException("interrupted while waiting to restart a rolled back write", interrupted);
        }
    }

    /** Whether a voucher item's unique id has already been redeemed. */
    public boolean isUsed(String uid) throws SQLException {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                 "SELECT 1 FROM provouchers_used_vouchers WHERE uid = ?")) {
            statement.setString(1, uid);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    /**
     * Records a unique id as redeemed by {@code player} at {@code redeemedAt} (epoch millis). Returns
     * {@code true} when the stored row is this claim, and {@code false} when the id is claimed by
     * anything else.
     *
     * <p>When the insert fails, the row is read back in autocommit, since PostgreSQL aborts a
     * transaction after a failed statement: a row matching this claim returns {@code true}, any other
     * row returns {@code false}, and no row rethrows the insert's failure.
     */
    public boolean recordUse(String uid, UUID player, long redeemedAt) throws SQLException {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                 "INSERT INTO provouchers_used_vouchers (uid, player_uuid, redeemed_at) "
                     + "VALUES (?, ?, ?)")) {
            statement.setString(1, uid);
            statement.setString(2, player.toString());
            statement.setLong(3, redeemedAt);
            statement.executeUpdate();
            return true;
        } catch (SQLException ex) {
            // Read after the failed insert released its connection (the SQLite pool holds just one).
            UsedClaim stored = usedClaim(uid);
            if (stored == null) {
                throw ex;
            }
            return stored.player().equals(player.toString()) && stored.redeemedAt() == redeemedAt;
        }
    }

    /** Who claimed a unique id, and the epoch millis their claim was written with. */
    private record UsedClaim(String player, long redeemedAt) {
    }

    /** The stored claim of a unique id, or {@code null} when the id is unclaimed. */
    @Nullable
    private UsedClaim usedClaim(String uid) throws SQLException {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                 "SELECT player_uuid, redeemed_at FROM provouchers_used_vouchers WHERE uid = ?")) {
            statement.setString(1, uid);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? new UsedClaim(result.getString(1), result.getLong(2)) : null;
            }
        }
    }

    /**
     * Removes the claim {@link #recordUse} made of a unique id for {@code player} at
     * {@code redeemedAt}, making the item redeemable again. Deletes only the row that matches all
     * three values; returns whether a row was removed.
     */
    public boolean deleteUse(String uid, UUID player, long redeemedAt) throws SQLException {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                 "DELETE FROM provouchers_used_vouchers "
                     + "WHERE uid = ? AND player_uuid = ? AND redeemed_at = ?")) {
            statement.setString(1, uid);
            statement.setString(2, player.toString());
            statement.setLong(3, redeemedAt);
            return statement.executeUpdate() > 0;
        }
    }

    /**
     * How many times this player has redeemed this use key. A key is a code's literal
     * value, or {@code "voucher:<id>"} for an item voucher's use counters.
     */
    public int codeUsesByPlayer(String code, UUID player) throws SQLException {
        try (Connection connection = connection()) {
            return codeUsesByPlayer(connection, code, player);
        }
    }

    /** How many times this use key (a code, or {@code "voucher:<id>"}) was redeemed by anyone. */
    public long codeUsesTotal(String code) throws SQLException {
        try (Connection connection = connection()) {
            Long total = totalUses(connection, code);
            return total != null ? total : 0L;
        }
    }

    /** Which cap held a {@link UseReservation} below the requested count. */
    public enum UseLimit {
        /** Every requested use was reserved. */
        NONE,
        /** The player's own cap ran out. */
        PER_PLAYER,
        /** The global cap across all players ran out. */
        GLOBAL
    }

    /**
     * The outcome of {@link #reserveUses}: how many uses were reserved (zero when denied), and the cap
     * that held the reservation below the request, or {@link UseLimit#NONE} when all were reserved.
     */
    public record UseReservation(int reserved, UseLimit limit) {
    }

    /**
     * Atomically reserves up to {@code requested} uses of {@code key} for {@code player}: as many as
     * both caps still allow, where a negative cap ({@link #UNCAPPED}) leaves that count unlimited. The
     * player's count and the key's total move together in one transaction, or not at all.
     *
     * <p>Each update is conditional on its cap ({@code uses + n <= cap}), which the database checks
     * under the row lock. When an update matches no row, the transaction rolls back and the counts are
     * read again. Both rows are created beforehand in autocommit, because PostgreSQL aborts a transaction
     * after a failed statement, such as a duplicate insert from a concurrent first use. Every writer
     * locks the key's total before a player's row, so no two deadlock over that pair.
     *
     * <p>Blocking; call from an async context. Undo with {@link #releaseUses}.
     */
    public UseReservation reserveUses(String key, UUID player, int requested, int perPlayerCap, int globalCap)
        throws SQLException {
        if (requested < 1) {
            throw new IllegalArgumentException("requested must be at least 1, was " + requested);
        }
        return retryOnRollback(() -> reserveUsesOnce(key, player, requested, perPlayerCap, globalCap));
    }

    private UseReservation reserveUsesOnce(String key, UUID player, int requested, int perPlayerCap,
                                           int globalCap) throws SQLException {
        try (Connection connection = connection()) {
            for (int attempt = 0; attempt < MAX_WRITE_ATTEMPTS; attempt++) {
                long mine = ensurePlayerUses(connection, key, player);
                long total = ensureTotalUses(connection, key);
                long perPlayerLeft = perPlayerCap < 0 ? Long.MAX_VALUE : perPlayerCap - mine;
                long globalLeft = globalCap < 0 ? Long.MAX_VALUE : globalCap - total;
                int grant = (int) Math.max(0, Math.min(requested, Math.min(perPlayerLeft, globalLeft)));
                UseLimit limit = perPlayerLeft < requested ? UseLimit.PER_PLAYER
                    : globalLeft < requested ? UseLimit.GLOBAL
                    : UseLimit.NONE;
                if (grant == 0 || addUses(connection, key, player, grant, perPlayerCap, globalCap)) {
                    return new UseReservation(grant, limit);
                }
            }
        }
        throw contended("reserve", key);
    }

    /**
     * Gives back up to {@code count} uses of {@code key} reserved for {@code player}, taking the same
     * amount off the key's total, and returns how many were released. Never takes a count below zero:
     * at most the player's current count is released.
     *
     * <p>Blocking; call from an async context.
     */
    public int releaseUses(String key, UUID player, int count) throws SQLException {
        if (count < 1) {
            return 0;
        }
        return retryOnRollback(() -> releaseUsesOnce(key, player, count));
    }

    private int releaseUsesOnce(String key, UUID player, int count) throws SQLException {
        try (Connection connection = connection()) {
            for (int attempt = 0; attempt < MAX_WRITE_ATTEMPTS; attempt++) {
                Integer mine = playerUses(connection, key, player);
                int release = mine == null ? 0 : Math.min(count, mine);
                if (release == 0 || subtractUses(connection, key, player, release)) {
                    return release;
                }
            }
        }
        throw contended("release", key);
    }

    /**
     * Deletes every player's recorded uses of this key (a code, or {@code "voucher:<id>"}) and zeroes its total.
     * A key longer than the {@value #MAX_KEY_LENGTH} characters the key column holds has no recorded uses, so
     * clearing it does nothing.
     */
    public void clearUses(String key) throws SQLException {
        if (key.codePointCount(0, key.length()) > MAX_KEY_LENGTH) {
            return;
        }
        retryOnRollback(() -> {
            clearUsesOnce(key);
            return null;
        });
    }

    /**
     * Zeroes the key's total and then deletes its player rows in one transaction, first creating the total
     * when there is none so the clear always holds a lock on it. The total row is kept.
     *
     * <p>A writer that updated the total before this locked it has committed by the time the player-row delete
     * starts, so a PostgreSQL READ COMMITTED snapshot taken by that later statement includes its player row. A
     * writer that reaches the total after this locked it waits for the commit and then updates the zeroed total;
     * when this deleted that writer's player row, its player-row update matches nothing and it rolls back.
     */
    private void clearUsesOnce(String key) throws SQLException {
        try (Connection connection = connection()) {
            for (int attempt = 0; attempt < MAX_WRITE_ATTEMPTS; attempt++) {
                ensureTotalUses(connection, key);
                boolean cleared = inTransaction(connection, () -> {
                    try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE provouchers_use_totals SET uses = 0 WHERE code = ?")) {
                        statement.setString(1, key);
                        if (statement.executeUpdate() == 0) {
                            return false;
                        }
                    }
                    try (PreparedStatement statement = connection.prepareStatement(
                        "DELETE FROM provouchers_code_uses WHERE code = ?")) {
                        statement.setString(1, key);
                        statement.executeUpdate();
                    }
                    return true;
                });
                if (cleared) {
                    return;
                }
            }
        }
        throw contended("clear", key);
    }

    /** Deletes one player's recorded uses of this key, taking them off the key's total. */
    public void clearUses(String key, UUID player) throws SQLException {
        retryOnRollback(() -> {
            clearUsesOnce(key, player);
            return null;
        });
    }

    private void clearUsesOnce(String key, UUID player) throws SQLException {
        try (Connection connection = connection()) {
            for (int attempt = 0; attempt < MAX_WRITE_ATTEMPTS; attempt++) {
                Integer mine = playerUses(connection, key, player);
                if (mine == null || deletePlayerUses(connection, key, player, mine)) {
                    return;
                }
            }
        }
        throw contended("clear", key);
    }

    /**
     * Adds {@code amount} to the key's total and then the player's count in one transaction, each update
     * guarded by its cap when capped. Returns {@code false}, with nothing changed, when either update
     * matched no row: its cap no longer fits, or a concurrent clear deleted the row.
     */
    private boolean addUses(Connection connection, String key, UUID player, int amount,
                            int perPlayerCap, int globalCap) throws SQLException {
        return inTransaction(connection, () -> {
            try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE provouchers_use_totals SET uses = uses + ? WHERE code = ?"
                    + (globalCap < 0 ? "" : " AND uses + ? <= ?"))) {
                statement.setLong(1, amount);
                statement.setString(2, key);
                if (globalCap >= 0) {
                    statement.setLong(3, amount);
                    statement.setLong(4, globalCap);
                }
                if (statement.executeUpdate() == 0) {
                    return false;
                }
            }
            try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE provouchers_code_uses SET uses = uses + ?, updated_at = ? WHERE code = ? AND player_uuid = ?"
                    + (perPlayerCap < 0 ? "" : " AND uses + ? <= ?"))) {
                statement.setInt(1, amount);
                statement.setLong(2, System.currentTimeMillis());
                statement.setString(3, key);
                statement.setString(4, player.toString());
                if (perPlayerCap >= 0) {
                    statement.setInt(5, amount);
                    statement.setInt(6, perPlayerCap);
                }
                return statement.executeUpdate() > 0;
            }
        });
    }

    /**
     * Takes {@code amount} off the key's total and then the player's count in one transaction. Returns
     * {@code false}, with nothing changed, when the player's count has fallen below {@code amount}
     * since it was read.
     */
    private boolean subtractUses(Connection connection, String key, UUID player, int amount)
        throws SQLException {
        return inTransaction(connection, () -> {
            subtractTotal(connection, key, amount);
            try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE provouchers_code_uses SET uses = uses - ?, updated_at = ? "
                    + "WHERE code = ? AND player_uuid = ? AND uses >= ?")) {
                statement.setInt(1, amount);
                statement.setLong(2, System.currentTimeMillis());
                statement.setString(3, key);
                statement.setString(4, player.toString());
                statement.setInt(5, amount);
                return statement.executeUpdate() > 0;
            }
        });
    }

    /**
     * Takes {@code uses} off the total and then deletes the player's row only while it still holds
     * {@code uses}, in one transaction. Returns {@code false}, with nothing changed, when a concurrent writer
     * moved the count after it was read.
     */
    private boolean deletePlayerUses(Connection connection, String key, UUID player, int uses)
        throws SQLException {
        return inTransaction(connection, () -> {
            subtractTotal(connection, key, uses);
            try (PreparedStatement statement = connection.prepareStatement(
                "DELETE FROM provouchers_code_uses WHERE code = ? AND player_uuid = ? AND uses = ?")) {
                statement.setString(1, key);
                statement.setString(2, player.toString());
                statement.setInt(3, uses);
                return statement.executeUpdate() > 0;
            }
        });
    }

    /**
     * Takes {@code amount} off the key's total, clamped at zero for a total that has fallen behind the
     * player counts.
     */
    private static void subtractTotal(Connection connection, String key, long amount) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
            "UPDATE provouchers_use_totals SET uses = CASE WHEN uses >= ? THEN uses - ? ELSE 0 END "
                + "WHERE code = ?")) {
            statement.setLong(1, amount);
            statement.setLong(2, amount);
            statement.setString(3, key);
            statement.executeUpdate();
        }
    }

    /**
     * The player's recorded uses of {@code key}, first inserting a zero row when there is none so the
     * conditional update has a row to match. Runs in autocommit; when the insert fails and the row now
     * exists (a concurrent first use), returns its count. When the insert fails on a duplicate key and the
     * row is gone again (a concurrent clear removed it after the other writer inserted it), it starts over,
     * up to {@value #MAX_WRITE_ATTEMPTS} inserts.
     */
    static int ensurePlayerUses(Connection connection, String key, UUID player) throws SQLException {
        for (int attempt = 1; ; attempt++) {
            Integer uses = playerUses(connection, key, player);
            if (uses != null) {
                return uses;
            }
            try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO provouchers_code_uses (code, player_uuid, uses, updated_at) VALUES (?, ?, 0, ?)")) {
                statement.setString(1, key);
                statement.setString(2, player.toString());
                statement.setLong(3, System.currentTimeMillis());
                statement.executeUpdate();
                return 0;
            } catch (SQLException ex) {
                Integer raced = playerUses(connection, key, player);
                if (raced != null) {
                    return raced;
                }
                if (attempt >= MAX_WRITE_ATTEMPTS || !duplicateKey(ex)) {
                    throw ex;
                }
            }
        }
    }

    /** The key's total, first inserting a zero row when there is none; see {@link #ensurePlayerUses}. */
    static long ensureTotalUses(Connection connection, String key) throws SQLException {
        for (int attempt = 1; ; attempt++) {
            Long total = totalUses(connection, key);
            if (total != null) {
                return total;
            }
            try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO provouchers_use_totals (code, uses) VALUES (?, 0)")) {
                statement.setString(1, key);
                statement.executeUpdate();
                return 0L;
            } catch (SQLException ex) {
                Long raced = totalUses(connection, key);
                if (raced != null) {
                    return raced;
                }
                if (attempt >= MAX_WRITE_ATTEMPTS || !duplicateKey(ex)) {
                    throw ex;
                }
            }
        }
    }

    private int codeUsesByPlayer(Connection connection, String code, UUID player) throws SQLException {
        Integer uses = playerUses(connection, code, player);
        return uses != null ? uses : 0;
    }

    /** The player's recorded uses of {@code key}, or {@code null} when no row exists. */
    @Nullable
    private static Integer playerUses(Connection connection, String key, UUID player) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT uses FROM provouchers_code_uses WHERE code = ? AND player_uuid = ?")) {
            statement.setString(1, key);
            statement.setString(2, player.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getInt(1) : null;
            }
        }
    }

    /** The key's total uses, or {@code null} when no row exists. */
    @Nullable
    private static Long totalUses(Connection connection, String key) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT uses FROM provouchers_use_totals WHERE code = ?")) {
            statement.setString(1, key);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getLong(1) : null;
            }
        }
    }

    /** A unit of transactional work: returns {@code true} to commit or {@code false} to roll back. */
    @FunctionalInterface
    interface TransactionBody {
        boolean run() throws SQLException;
    }

    private boolean inTransaction(Connection connection, TransactionBody body) throws SQLException {
        return inTransaction(connection, provider::discard, body);
    }

    /**
     * Runs {@code body} in a transaction on {@code connection}, committing when it returns {@code true}
     * and rolling back when it returns {@code false} or throws. Returns what {@code body} returned.
     *
     * <p>When the rollback fails, the connection is handed to {@code discard} with auto-commit left off:
     * switching auto-commit back on commits an open transaction, which would keep the part of {@code body}
     * that ran.
     */
    static boolean inTransaction(Connection connection, Consumer<Connection> discard, TransactionBody body)
        throws SQLException {
        boolean previousAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        boolean commit;
        try {
            commit = body.run();
            if (commit) {
                connection.commit();
            } else {
                connection.rollback();
            }
        } catch (SQLException | RuntimeException ex) {
            try {
                connection.rollback();
            } catch (SQLException rollbackFailure) {
                ex.addSuppressed(rollbackFailure);
                discard.accept(connection);
                throw ex;
            }
            try {
                connection.setAutoCommit(previousAutoCommit);
            } catch (SQLException restoreFailure) {
                ex.addSuppressed(restoreFailure);
            }
            throw ex;
        }
        connection.setAutoCommit(previousAutoCommit);
        return commit;
    }

    /** The failure raised when a use-count write keeps losing to concurrent writers. */
    private static SQLException contended(String operation, String key) {
        return new SQLException("Could not " + operation + " uses of '" + key + "': "
            + MAX_WRITE_ATTEMPTS + " attempts in a row conflicted with concurrent writes");
    }

    /** Stores (or replaces) a player's cooldown expiry for a voucher, in epoch millis. */
    public void setCooldown(UUID player, String voucherId, long expiresAt) throws SQLException {
        try (Connection connection = connection()) {
            int updated;
            try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE provouchers_cooldowns SET expires_at = ? WHERE player_uuid = ? "
                    + "AND voucher_id = ?")) {
                statement.setLong(1, expiresAt);
                statement.setString(2, player.toString());
                statement.setString(3, voucherId);
                updated = statement.executeUpdate();
            }
            if (updated == 0) {
                try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO provouchers_cooldowns (player_uuid, voucher_id, expires_at) "
                        + "VALUES (?, ?, ?)")) {
                    statement.setString(1, player.toString());
                    statement.setString(2, voucherId);
                    statement.setLong(3, expiresAt);
                    statement.executeUpdate();
                }
            }
        }
    }

    /** A player's still-active cooldowns: voucher id to expiry epoch millis (after {@code now}). */
    public Map<String, Long> activeCooldowns(UUID player, long now) throws SQLException {
        Map<String, Long> cooldowns = new HashMap<>();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                 "SELECT voucher_id, expires_at FROM provouchers_cooldowns WHERE player_uuid = ? "
                     + "AND expires_at > ?")) {
            statement.setString(1, player.toString());
            statement.setLong(2, now);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    cooldowns.put(result.getString(1), result.getLong(2));
                }
            }
        }
        return cooldowns;
    }

    /**
     * Queues a virtual voucher in a player's stash as its own row. Rows are never merged or updated
     * after insert; the menu groups matching rows for display.
     */
    public void addStash(StashEntry entry) throws SQLException {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                 "INSERT INTO provouchers_stash "
                     + "(id, player_uuid, voucher_id, amount, arg, source, created_at, expires_at) "
                     + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
            statement.setString(1, entry.id().toString());
            statement.setString(2, entry.player().toString());
            statement.setString(3, entry.voucherId());
            statement.setInt(4, entry.amount());
            if (entry.arg() != null) {
                statement.setString(5, entry.arg());
            } else {
                statement.setNull(5, Types.VARCHAR);
            }
            statement.setString(6, entry.source().name());
            statement.setLong(7, entry.createdAt());
            if (entry.expiresAt() != null) {
                statement.setLong(8, entry.expiresAt());
            } else {
                statement.setNull(8, Types.BIGINT);
            }
            statement.executeUpdate();
        }
    }

    /**
     * Puts a claimed entry back exactly as it was read: same id, amount, argument, source, and
     * timestamps. Returns {@code false}, adding nothing, when a row with its id already exists.
     */
    public boolean restoreStash(StashEntry entry) throws SQLException {
        try {
            addStash(entry);
            return true;
        } catch (SQLException ex) {
            // Checked after the failed insert released its connection (the SQLite pool holds just one).
            if (hasStash(entry.id())) {
                return false;
            }
            throw ex;
        }
    }

    private boolean hasStash(UUID id) throws SQLException {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                 "SELECT 1 FROM provouchers_stash WHERE id = ?")) {
            statement.setString(1, id.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    /** A player's still-live (unexpired at {@code now}) stash entries, oldest first. */
    public List<StashEntry> listStash(UUID player, long now) throws SQLException {
        List<StashEntry> entries = new ArrayList<>();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                 "SELECT id, voucher_id, amount, arg, source, created_at, expires_at "
                     + "FROM provouchers_stash WHERE player_uuid = ? "
                     + "AND (expires_at IS NULL OR expires_at > ?) ORDER BY created_at ASC")) {
            statement.setString(1, player.toString());
            statement.setLong(2, now);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    long expiresValue = result.getLong("expires_at");
                    Long expiresAt = result.wasNull() ? null : expiresValue;
                    entries.add(new StashEntry(
                        UUID.fromString(result.getString("id")), player, result.getString("voucher_id"),
                        result.getInt("amount"), result.getString("arg"),
                        StashSource.fromStored(result.getString("source")),
                        result.getLong("created_at"), expiresAt));
                }
            }
        }
        return entries;
    }

    /**
     * Atomically claims one stash entry, removing it only while it still holds the amount it was read
     * with. Returns {@code true} only for the call that removed it. The amount check refuses a row that
     * an older version sharing the database merged a delivery into after it was read.
     */
    public boolean claimStash(StashEntry entry) throws SQLException {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                 "DELETE FROM provouchers_stash WHERE id = ? AND amount = ?")) {
            statement.setString(1, entry.id().toString());
            statement.setInt(2, entry.amount());
            return statement.executeUpdate() > 0;
        }
    }

    /**
     * Removes every entry that has expired at or before {@code now}, in one transaction. Returns the
     * number of vouchers the removed entries held, counting only the entries this call removed.
     */
    public long pruneExpiredStash(long now) throws SQLException {
        try (Connection connection = connection()) {
            long[] vouchers = {0};
            inTransaction(connection, () -> {
                Map<String, Integer> expired = new LinkedHashMap<>();
                try (PreparedStatement select = connection.prepareStatement(
                    "SELECT id, amount FROM provouchers_stash WHERE expires_at IS NOT NULL AND expires_at <= ?")) {
                    select.setLong(1, now);
                    try (ResultSet rows = select.executeQuery()) {
                        while (rows.next()) {
                            expired.put(rows.getString(1), rows.getInt(2));
                        }
                    }
                }
                try (PreparedStatement delete = connection.prepareStatement(
                    "DELETE FROM provouchers_stash WHERE id = ? AND amount = ? AND expires_at <= ?")) {
                    for (Map.Entry<String, Integer> entry : expired.entrySet()) {
                        delete.setString(1, entry.getKey());
                        delete.setInt(2, entry.getValue());
                        delete.setLong(3, now);
                        if (delete.executeUpdate() > 0) {
                            vouchers[0] += entry.getValue();
                        }
                    }
                }
                return true;
            });
            return vouchers[0];
        }
    }
}
