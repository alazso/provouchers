package so.alaz.provouchers.redeem;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Remembers which duplicate vouchers were already reported since the plugin was enabled, so a duplicate
 * counts toward the metrics once and staff hear about it once per player, however often it is clicked.
 * Each kind of entry is kept up to {@link #CAPACITY}, forgetting first the one recorded least recently.
 * Thread-safe.
 */
final class DuplicateReports {

    static final int CAPACITY = 4096;

    private final Set<String> counted = bounded();
    private final Set<String> alerted = bounded();

    /** Records the duplicate {@code uid} and returns whether it was not recorded yet, which is when it is counted. */
    boolean firstCount(String uid) {
        return counted.add(uid);
    }

    /** Whether staff have not heard yet that {@code player} presented the duplicate {@code uid}. */
    boolean alertDue(String uid, UUID player) {
        return !alerted.contains(alertKey(uid, player));
    }

    /** Records that staff heard that {@code player} presented the duplicate {@code uid}. */
    void alerted(String uid, UUID player) {
        alerted.add(alertKey(uid, player));
    }

    private static String alertKey(String uid, UUID player) {
        return uid + '/' + player;
    }

    private static Set<String> bounded() {
        // Access order, so adding an entry that is already present makes it the most recent one.
        Map<String, Boolean> entries = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                return size() > CAPACITY;
            }
        };
        return Collections.synchronizedSet(Collections.newSetFromMap(entries));
    }
}
