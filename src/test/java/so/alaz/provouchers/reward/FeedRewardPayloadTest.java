package so.alaz.provouchers.reward;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FeedRewardPayloadTest {

    @Test
    void fullFillsFoodAndSaturationAndClearsExhaustion() {
        FeedRewardPayload.Fed full = new FeedRewardPayload.Fed(20, 20f, true);
        assertThat(FeedRewardPayload.parse("full").feed(3, 0f)).isEqualTo(full);
        assertThat(FeedRewardPayload.parse("").feed(3, 0f)).isEqualTo(full);
        assertThat(FeedRewardPayload.parse("FULL").feed(20, 20f)).isEqualTo(full);
    }

    @Test
    void addsFoodUpToTwentyAndLeavesSaturationWithoutASecondNumber() {
        assertThat(FeedRewardPayload.parse("6").feed(10, 3f)).isEqualTo(new FeedRewardPayload.Fed(16, 3f, false));
        assertThat(FeedRewardPayload.parse("6").feed(18, 5f)).isEqualTo(new FeedRewardPayload.Fed(20, 5f, false));
        assertThat(FeedRewardPayload.parse("30").feed(0, 0f)).isEqualTo(new FeedRewardPayload.Fed(20, 0f, false));
    }

    @Test
    void addsSaturationUpToTheNewFoodLevel() {
        assertThat(FeedRewardPayload.parse("6 4").feed(10, 3f)).isEqualTo(new FeedRewardPayload.Fed(16, 7f, false));
        assertThat(FeedRewardPayload.parse("6 40").feed(10, 3f)).isEqualTo(new FeedRewardPayload.Fed(16, 16f, false));
        assertThat(FeedRewardPayload.parse("1 0.5").feed(0, 0f)).isEqualTo(new FeedRewardPayload.Fed(1, 0.5f, false));
    }

    @Test
    void acceptsPlaceholdersAtLoadAndChecksThemOnceFilledIn() {
        FeedRewardPayload deferred = FeedRewardPayload.parse("%random:1-6% 2");
        assertThatThrownBy(() -> deferred.feed(10, 0f)).isInstanceOf(IllegalArgumentException.class);
        assertThat(FeedRewardPayload.parse("6 %random:1-3%").text()).isEqualTo("6 %random:1-3%");
    }

    @Test
    void rejectsABadPayloadAtLoad() {
        for (String text : new String[] {"0", "-2", "abc", "6.5", "6 x", "6 0", "6 4 2", "50%", "6 50%"}) {
            assertThatThrownBy(() -> FeedRewardPayload.parse(text))
                .as(text)
                .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
