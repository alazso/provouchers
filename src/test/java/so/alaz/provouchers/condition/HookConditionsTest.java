package so.alaz.provouchers.condition;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import so.alaz.provouchers.hook.HookRegistry;
import so.alaz.provouchers.hook.RegionHook;
import so.alaz.provouchers.platform.Text;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class HookConditionsTest {

    @Test
    void aRegionLowercasedInATurkishLocaleMatchesItsConfiguredName() {
        assertThat(regionCondition(List.of("VIP"), List.of("vıp")).test(context()).getPassed()).isTrue();
    }

    @Test
    void aRegionMatchesItsConfiguredNameInAnyCase() {
        assertThat(regionCondition(List.of("Spawn"), List.of("spawn")).test(context()).getPassed()).isTrue();
    }

    private static Condition regionCondition(List<String> configured, List<String> regionIds) {
        HookRegistry hooks = new HookRegistry();
        hooks.register(RegionHook.class, new RegionHook() {
            @Override
            public List<String> regionsAt(Location location) {
                return regionIds;
            }

            @Override
            public String name() {
                return "WorldGuard";
            }

            @Override
            public boolean isAvailable() {
                return true;
            }
        });
        List<Condition> built = new ConditionRegistry(new Text(), hooks)
            .buildFromMaps(List.of(Map.of("type", "region", "regions", configured)));
        assertThat(built).hasSize(1);
        return built.getFirst();
    }

    private static ConditionContext context() {
        Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] {Player.class},
            (proxy, method, args) -> null);
        return ConditionContext.of(player, null);
    }
}
