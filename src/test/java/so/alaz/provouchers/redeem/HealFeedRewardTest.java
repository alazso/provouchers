package so.alaz.provouchers.redeem;

import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HealFeedRewardTest {

    @Test
    void healsUpToTheMaximumWithACustomRegainReason() {
        List<String> calls = new ArrayList<>();
        RewardExecutor.heal(player(Map.of("getHealth", 12.0, "isDead", false), calls), 20, "full");
        assertThat(calls).containsExactly("heal 8.0 " + EntityRegainHealthEvent.RegainReason.CUSTOM);
    }

    @Test
    void doesNotHealAPlayerAtTheMaximumOrADeadOne() {
        List<String> calls = new ArrayList<>();
        RewardExecutor.heal(player(Map.of("getHealth", 20.0, "isDead", false), calls), 20, "6");
        RewardExecutor.heal(player(Map.of("getHealth", 0.0, "isDead", true), calls), 20, "6");
        assertThat(calls).isEmpty();
    }

    @Test
    void feedsAndClearsExhaustionOnlyWhenFull() {
        List<String> calls = new ArrayList<>();
        Player player = player(Map.of("getFoodLevel", 10, "getSaturation", 3f), calls);
        RewardExecutor.feed(player, "6 4");
        assertThat(calls).containsExactly("setFoodLevel 16", "setSaturation 7.0");

        calls.clear();
        RewardExecutor.feed(player, "full");
        assertThat(calls).containsExactly("setFoodLevel 20", "setSaturation 20.0", "setExhaustion 0.0");
    }

    @Test
    void failsWithoutChangingThePlayerWhenAPlaceholderLeftTheAmountEmpty() {
        List<String> calls = new ArrayList<>();
        Player player = player(Map.of("getHealth", 12.0, "isDead", false, "getFoodLevel", 10, "getSaturation", 3f),
            calls);
        assertThatThrownBy(() -> RewardExecutor.heal(player, 20, "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RewardExecutor.feed(player, " ")).isInstanceOf(IllegalArgumentException.class);
        assertThat(calls).isEmpty();
    }

    /** A player answering the named getters from {@code values} and recording every heal and food setter call. */
    private static Player player(Map<String, Object> values, List<String> calls) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] {Player.class},
            (proxy, method, args) -> {
                String name = method.getName();
                if (values.containsKey(name)) {
                    return values.get(name);
                }
                if (name.equals("heal") || name.startsWith("set")) {
                    StringBuilder call = new StringBuilder(name);
                    for (Object arg : args) {
                        call.append(' ').append(arg);
                    }
                    calls.add(call.toString());
                    return null;
                }
                throw new UnsupportedOperationException(name);
            });
    }
}
