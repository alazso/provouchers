package so.alaz.provouchers.redeem;

import org.junit.jupiter.api.Test;
import so.alaz.provouchers.reward.RewardLine;
import so.alaz.provouchers.reward.RewardSet;
import so.alaz.provouchers.reward.RewardType;
import so.alaz.provouchers.reward.WebhookSpec;
import so.alaz.provouchers.voucher.VoucherCode;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CodeArgumentTest {

    private static final String WEBHOOK = "https://discord.com/api/webhooks/1/abc";

    @Test
    void aCodeWithoutHasArgumentTakesNoArgument() {
        VoucherCode code = code(false, List.of(new RewardLine(RewardType.MESSAGE, "hi %arg%")), List.of(), Map.of());

        assertThat(RedeemHandler.argumentDenial(code, null)).isNull();
        assertThat(RedeemHandler.argumentDenial(code, "Steve")).isEqualTo("code.argument-not-accepted");
    }

    @Test
    void aCodeWithHasArgumentNeedsOneAndTextRewardsTakeAnyText() {
        VoucherCode code = code(true, List.of(
            new RewardLine(RewardType.BROADCAST, "<green>%player% was referred by %arg%!"),
            new RewardLine(RewardType.CURRENCY, "give 100")), List.of(), Map.of());

        assertThat(RedeemHandler.argumentDenial(code, null)).isEqualTo("code.argument-required");
        assertThat(RedeemHandler.argumentDenial(code, "<red>[Staff] Notch %player_name%")).isNull();
    }

    @Test
    void aTextRewardWithTheArgumentInsideATagTakesOnlyAWord() {
        VoucherCode code = code(true, List.of(new RewardLine(RewardType.MESSAGE,
            "<click:copy_to_clipboard:'%arg%'>Copy your note</click>")), List.of(), Map.of());

        assertThat(RedeemHandler.argumentDenial(code, "hello world")).isEqualTo("code.invalid-argument");
        assertThat(RedeemHandler.argumentDenial(code, "hello")).isNull();
    }

    @Test
    void aCommandUsingTheArgumentTakesOnlyAWord() {
        VoucherCode code = code(true, List.of(new RewardLine(RewardType.CONSOLE_COMMAND, "give %arg% diamond 1")),
            List.of(), Map.of());

        assertThat(RedeemHandler.argumentDenial(code, ".Steve_99")).isNull();
        assertThat(RedeemHandler.argumentDenial(code, "-5")).isNull();
        for (String typed : List.of("@a", "*", "Notch 64", "50%", "<red>x", "a|b", "{arg}")) {
            assertThat(RedeemHandler.argumentDenial(code, typed)).as(typed).isEqualTo("code.invalid-argument");
        }
    }

    @Test
    void aLineInARandomSetAndTheCurlyFormCount() {
        VoucherCode code = code(true, List.of(new RewardLine(RewardType.MESSAGE, "hi %arg%")),
            List.of(new RewardSet(1, List.of(new RewardLine(RewardType.PLAYER_COMMAND, "msg {arg} hi")))), Map.of());

        assertThat(RedeemHandler.argumentDenial(code, "two words")).isEqualTo("code.invalid-argument");
        assertThat(RedeemHandler.argumentDenial(code, "Steve")).isNull();
    }

    @Test
    void aDiscordLineCountsWhenItOrItsWebhookTemplateUsesTheArgument() {
        Map<String, WebhookSpec> webhooks = Map.of(
            "plain", new WebhookSpec(WEBHOOK, null),
            "embed", new WebhookSpec(WEBHOOK, Map.of("embeds", List.of(Map.of("title", "Referred by %arg%")))));
        RewardLine message = new RewardLine(RewardType.MESSAGE, "thanks, %arg%");

        VoucherCode plain = code(true, List.of(message, new RewardLine(RewardType.DISCORD, "@plain someone redeemed")),
            List.of(), webhooks);
        VoucherCode inline = code(true, List.of(message, new RewardLine(RewardType.DISCORD, WEBHOOK + " by %arg%")),
            List.of(), webhooks);
        VoucherCode template = code(true, List.of(message, new RewardLine(RewardType.DISCORD, "@Embed")),
            List.of(), webhooks);

        assertThat(RedeemHandler.argumentDenial(plain, "@everyone look")).isNull();
        assertThat(RedeemHandler.argumentDenial(inline, "@everyone")).isEqualTo("code.invalid-argument");
        assertThat(RedeemHandler.argumentDenial(template, "@everyone")).isEqualTo("code.invalid-argument");
        assertThat(RedeemHandler.argumentDenial(template, "Steve")).isNull();
    }

    @Test
    void onlyTheFourTextRewardsRenderTheArgument() {
        assertThat(Arrays.stream(RewardType.values()).filter(RewardExecutor::rendersArgument))
            .containsExactlyInAnyOrder(RewardType.MESSAGE, RewardType.BROADCAST, RewardType.TITLE,
                RewardType.ACTIONBAR);
    }

    private static VoucherCode code(boolean hasArgument, List<RewardLine> rewards, List<RewardSet> randomRewards,
                                    Map<String, WebhookSpec> webhooks) {
        return new VoucherCode("refer", false, -1, 1, null, null, List.<Map<String, Object>>of(), rewards,
            randomRewards, Map.of(), hasArgument, true, null, webhooks, Map.of());
    }
}
