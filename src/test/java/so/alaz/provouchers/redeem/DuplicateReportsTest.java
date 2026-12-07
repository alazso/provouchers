package so.alaz.provouchers.redeem;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DuplicateReportsTest {

    @Test
    void countsEachDuplicateOnce() {
        DuplicateReports reports = new DuplicateReports();

        assertThat(reports.firstCount("a")).isTrue();
        assertThat(reports.firstCount("a")).isFalse();
        assertThat(reports.firstCount("b")).isTrue();
    }

    @Test
    void alertsUntilStaffHeardPerPlayerAndDuplicate() {
        DuplicateReports reports = new DuplicateReports();
        UUID steve = UUID.randomUUID();
        UUID alex = UUID.randomUUID();

        assertThat(reports.alertDue("a", steve)).isTrue();
        assertThat(reports.alertDue("a", steve)).isTrue();

        reports.alerted("a", steve);

        assertThat(reports.alertDue("a", steve)).isFalse();
        assertThat(reports.alertDue("a", alex)).isTrue();
        assertThat(reports.alertDue("b", steve)).isTrue();
    }

    @Test
    void countingAndAlertingAreKeptApart() {
        DuplicateReports reports = new DuplicateReports();
        UUID steve = UUID.randomUUID();

        assertThat(reports.firstCount("a")).isTrue();
        assertThat(reports.alertDue("a", steve)).isTrue();

        reports.alerted("b", steve);

        assertThat(reports.firstCount("b")).isTrue();
    }

    @Test
    void forgetsTheLeastRecentlyCountedDuplicateBeyondTheCapacity() {
        DuplicateReports reports = new DuplicateReports();
        for (int i = 0; i < DuplicateReports.CAPACITY; i++) {
            assertThat(reports.firstCount("uid-" + i)).isTrue();
        }
        assertThat(reports.firstCount("uid-0")).isFalse();

        assertThat(reports.firstCount("new")).isTrue();

        assertThat(reports.firstCount("uid-0")).isFalse();
        assertThat(reports.firstCount("uid-1")).isTrue();
    }

    @Test
    void forgetsTheLeastRecentlyRecordedAlertBeyondTheCapacity() {
        DuplicateReports reports = new DuplicateReports();
        UUID steve = UUID.randomUUID();
        for (int i = 0; i < DuplicateReports.CAPACITY; i++) {
            reports.alerted("uid-" + i, steve);
        }
        reports.alerted("uid-0", steve);

        reports.alerted("new", steve);

        assertThat(reports.alertDue("uid-0", steve)).isFalse();
        assertThat(reports.alertDue("uid-1", steve)).isTrue();
        assertThat(reports.alertDue("new", steve)).isFalse();
    }
}
