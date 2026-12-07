package so.alaz.provouchers.redeem;

import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import so.alaz.provouchers.config.VoucherParser;
import so.alaz.provouchers.give.BundleService;
import so.alaz.provouchers.give.VoucherGiveService;
import so.alaz.provouchers.metrics.ErrorReports;
import so.alaz.provouchers.metrics.MetricCounters;
import so.alaz.provouchers.reward.RewardLine;
import so.alaz.provouchers.reward.RewardRefs;
import so.alaz.provouchers.reward.RewardType;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;

import static org.assertj.core.api.Assertions.assertThat;

/** Which failed rewards {@link RewardExecutor} sends to {@link ErrorReports}, besides logging each one. */
class RewardFailureReportTest {

    private final List<String> logs = new ArrayList<>();
    private final List<String> reports = new ArrayList<>();
    private final VoucherRegistry registry = new VoucherRegistry();

    @BeforeEach
    void setUp() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("item:\n  material: PAPER\n");
        registry.register(VoucherParser.parseVoucher(yaml, "crate"));
        ErrorReports.install((source, error) -> reports.add(source + ": " + error));
    }

    @AfterEach
    void tearDown() {
        ErrorReports.clear();
    }

    @Test
    void aTypedIdThatNamesNothingIsLoggedAndNotReported() {
        RewardExecutor executor = executor(null);

        for (String typed : List.of("swrod", "Notch", "kit.vip", "a:b")) {
            executor.execute(player(), "code PICK", List.of(line(RewardType.VOUCHER, "%arg%"),
                line(RewardType.BUNDLE, "%arg% 2"), line(RewardType.TELEPORT, "@%arg%")), typed, false,
                RewardRefs.NONE);
        }

        assertThat(reports).isEmpty();
        assertThat(logs).hasSize(12).startsWith(
            "Reward 'voucher: %arg%' in code PICK failed: no voucher 'swrod' is loaded",
            "Reward 'bundle: %arg% 2' in code PICK failed: no bundle 'swrod' is loaded",
            "Reward 'teleport: @%arg%' in code PICK failed: no location named 'swrod'");
    }

    @Test
    void aTypedValueThatIsNotValidIsLoggedAndNotReported() {
        RewardExecutor executor = executor(null);

        executor.execute(player(), "code PICK", List.of(line(RewardType.ITEM, "PAPER %arg%"),
            line(RewardType.XP, "%arg%"), line(RewardType.VOUCHER, "crate %arg%"),
            line(RewardType.TELEPORT, "world %arg% 64 0")), "lots", false, RewardRefs.NONE);

        assertThat(reports).isEmpty();
        assertThat(logs).containsExactly(
            "Reward 'item: PAPER %arg%' in code PICK failed: item reward amount 'lots' is not a number",
            "Reward 'xp: %arg%' in code PICK failed: xp amount 'lots' is not a number",
            "Reward 'voucher: crate %arg%' in code PICK failed: voucher reward amount 'lots' is not a whole number"
                + " from 1 to 2304",
            "Reward 'teleport: world %arg% 64 0' in code PICK failed: x 'lots' is not a number");
    }

    @Test
    void aFailureOtherThanAValueIsStillReported() {
        // No give service, so giving the loaded voucher fails with a NullPointerException.
        RewardExecutor executor = executor(null);

        executor.execute(player(), "voucher starter", List.of(line(RewardType.VOUCHER, "crate 2")), null, false,
            RewardRefs.NONE);

        assertThat(logs).hasSize(1);
        assertThat(logs.getFirst()).startsWith("Reward 'voucher: crate 2' in voucher starter failed: ");
        assertThat(reports).hasSize(1);
        assertThat(reports.getFirst()).startsWith("reward.voucher: java.lang.NullPointerException");
    }

    /** An executor with only what voucher, bundle, item amount, xp and teleport failures reach. */
    private RewardExecutor executor(VoucherGiveService gives) {
        return new RewardExecutor(null, null, null, null, null, logger(), null, null, registry, gives,
            new BundleService(registry, gives, new MetricCounters()));
    }

    private static RewardLine line(RewardType type, String payload) {
        return new RewardLine(type, payload);
    }

    private static Player player() {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] {Player.class},
            (proxy, method, args) -> {
                if (method.getName().equals("getName")) {
                    return "Steve";
                }
                throw new UnsupportedOperationException(method.getName());
            });
    }

    /** A logger that records each warning with its {@code {}} filled in. */
    private ComponentLogger logger() {
        return (ComponentLogger) Proxy.newProxyInstance(ComponentLogger.class.getClassLoader(),
            new Class<?>[] {ComponentLogger.class}, (proxy, method, args) -> {
                if (!method.getName().equals("warn")) {
                    throw new UnsupportedOperationException(method.getName());
                }
                String line = (String) args[0];
                Object[] values = args.length > 1 && args[1] instanceof Object[] array ? array
                    : Arrays.copyOfRange(args, 1, args.length);
                for (Object value : values) {
                    line = line.replaceFirst("\\{}", Matcher.quoteReplacement(String.valueOf(value)));
                }
                logs.add(line);
                return null;
            });
    }
}
