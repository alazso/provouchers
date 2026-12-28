package so.alaz.provouchers.migrate;

import java.util.List;

/**
 * The outcome of one migration run: what was imported, what of it was held for review, what was
 * skipped (and why), and every source key with no ProVouchers equivalent. Warnings are never truncated.
 *
 * @param imported display labels for each imported voucher or code
 * @param held     the labels in {@code imported} of each voucher or code written disabled for review, once
 *                 each however many warnings name it
 * @param skipped  entries not imported, each with a reason (such as an id clash)
 * @param warnings keys or settings with no ProVouchers equivalent
 */
public record MigrationReport(List<String> imported, List<String> held, List<String> skipped,
                              List<String> warnings) {

    public MigrationReport {
        imported = List.copyOf(imported);
        held = List.copyOf(held);
        skipped = List.copyOf(skipped);
        warnings = List.copyOf(warnings);
    }
}
