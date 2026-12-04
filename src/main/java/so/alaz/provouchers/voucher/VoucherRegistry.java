package so.alaz.provouchers.voucher;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The in-memory store of loaded vouchers, codes and bundles. Lookups are case-insensitive
 * for voucher and bundle ids; codes honour their own case-sensitivity flag. A full reload
 * replaces every voucher, code and bundle in one step through {@link #replaceWith}, so a
 * lookup from any thread sees either the old set or the new one, never a partial one.
 *
 * <p>Each code remembers the code file that registered it, so reloading one file through
 * {@link #replaceFileCodes} drops the codes that file no longer lists. A code that two files list belongs to the
 * one registered last; when that file stops listing it, the code passes to the other file that lists it, the one
 * whose file name sorts last, as a full reload would choose. Changes are serialized on this object; lookups run
 * on any thread without waiting.
 */
public final class VoucherRegistry {

    /**
     * Every code one file lists, by key, including those another file's code answers to, whether the file lists
     * them under {@code codes:}, and the file's name. Never changed after it is made.
     */
    private record FileCodes(Map<String, VoucherCode> listed, boolean pool, String fileName) {
    }

    /**
     * One complete set of vouchers, codes and bundles; replaced as a whole on a full reload. {@code codeFiles} maps a
     * code key to the file whose code answers to it, {@code files} maps a file id to the codes it lists, and
     * {@code unusual} holds the codes whose text is not all ASCII, which a lookup cannot find by key alone.
     */
    private record Contents(Map<String, Voucher> vouchers, Map<String, VoucherCode> codes,
                            Map<String, String> codeFiles, Map<String, FileCodes> files,
                            Map<String, VoucherCode> unusual, Map<String, VoucherBundle> bundles) {

        Contents() {
            this(new ConcurrentHashMap<>(), new ConcurrentHashMap<>(), new ConcurrentHashMap<>(),
                new ConcurrentHashMap<>(), new ConcurrentHashMap<>(), new ConcurrentHashMap<>());
        }

        Contents copy() {
            return new Contents(new ConcurrentHashMap<>(vouchers), new ConcurrentHashMap<>(codes),
                new ConcurrentHashMap<>(codeFiles), new ConcurrentHashMap<>(files), new ConcurrentHashMap<>(unusual),
                new ConcurrentHashMap<>(bundles));
        }
    }

    private volatile Contents contents = new Contents();

    /** Registers a voucher, replacing any existing voucher with the same id. */
    public synchronized void register(Voucher voucher) {
        contents.vouchers().put(voucher.id().toLowerCase(Locale.ROOT), voucher);
    }

    /** Registers a bundle, replacing any existing bundle with the same id, ignoring case. */
    public synchronized void register(VoucherBundle bundle) {
        contents.bundles().put(bundle.id().toLowerCase(Locale.ROOT), bundle);
    }

    /** Registers a code that belongs to no file, replacing any existing code with the same key. */
    public synchronized void register(VoucherCode code) {
        put(contents, code, null);
    }

    /**
     * Makes {@code codes} the codes of the code file {@code fileId}: registers each one, replacing any code with the
     * same key, and releases every code this file listed before that is not among them.
     *
     * @param fileName the name of the file, which decides the file a released code passes to
     * @param pool     whether the file lists its codes under {@code codes:}
     */
    public synchronized void replaceFileCodes(String fileId, String fileName, List<VoucherCode> codes, boolean pool) {
        Contents current = contents;
        Map<String, VoucherCode> listed = new LinkedHashMap<>();
        for (VoucherCode code : codes) {
            listed.put(code.key(), code);
            put(current, code, fileId);
        }
        FileCodes previous = current.files().put(fileId,
            new FileCodes(Collections.unmodifiableMap(listed), pool, fileName));
        if (previous != null) {
            for (String key : previous.listed().keySet()) {
                if (!listed.containsKey(key)) {
                    release(current, key, fileId);
                }
            }
        }
    }

    /**
     * Forgets the code file {@code fileId} and releases every code it listed.
     *
     * @return whether such a file was registered
     */
    public synchronized boolean removeCodeFile(String fileId) {
        Contents current = contents;
        FileCodes removed = current.files().remove(fileId);
        if (removed == null) {
            return false;
        }
        for (String key : removed.listed().keySet()) {
            release(current, key, fileId);
        }
        return true;
    }

    /**
     * When {@code fileId}'s code answers to {@code key}, hands the key to the other file that lists it whose file
     * name sorts last, or unregisters it when no other file lists it.
     */
    private static void release(Contents into, String key, String fileId) {
        if (!fileId.equals(into.codeFiles().get(key))) {
            return;
        }
        String heir = null;
        String heirName = null;
        for (Map.Entry<String, FileCodes> file : into.files().entrySet()) {
            String id = file.getKey();
            String name = file.getValue().fileName();
            if (!id.equals(fileId) && file.getValue().listed().containsKey(key)
                && (heirName == null || name.compareTo(heirName) > 0)) {
                heir = id;
                heirName = name;
            }
        }
        if (heir != null) {
            put(into, into.files().get(heir).listed().get(key), heir);
            return;
        }
        into.codes().remove(key);
        into.codeFiles().remove(key);
        into.unusual().remove(key);
    }

    private static void put(Contents into, VoucherCode code, @Nullable String fileId) {
        String key = code.key();
        if (fileId == null) {
            into.codeFiles().remove(key);
        } else {
            into.codeFiles().put(key, fileId);
        }
        into.codes().put(key, code);
        if (isAscii(code.code())) {
            into.unusual().remove(key);
        } else {
            into.unusual().put(key, code);
        }
    }

    public Optional<Voucher> getVoucher(String id) {
        return Optional.ofNullable(contents.vouchers().get(id.toLowerCase(Locale.ROOT)));
    }

    public Optional<VoucherBundle> getBundle(String id) {
        return Optional.ofNullable(contents.bundles().get(id.toLowerCase(Locale.ROOT)));
    }

    /**
     * The code matching this typed input, honouring per-code case-sensitivity. An input of ASCII characters is
     * looked up by key and then compared with the codes that are not all ASCII; any other input is compared with
     * every code.
     */
    @Nullable
    public VoucherCode findCode(String input) {
        Contents current = contents;
        Map<String, VoucherCode> codes = current.codes();
        VoucherCode caseInsensitive = codes.get(input.toLowerCase(Locale.ROOT));
        if (caseInsensitive != null && caseInsensitive.matches(input)) {
            return caseInsensitive;
        }
        VoucherCode exact = codes.get(input);
        if (exact != null && exact.matches(input)) {
            return exact;
        }
        // Two ASCII texts are equal ignoring case exactly when their lower-case forms are equal, so an ASCII code
        // that matches an ASCII input was found by its key above.
        Collection<VoucherCode> candidates = isAscii(input) ? current.unusual().values() : codes.values();
        for (VoucherCode code : candidates) {
            if (code.matches(input)) {
                return code;
            }
        }
        return null;
    }

    /** All loaded voucher ids, sorted. */
    public List<String> voucherIds() {
        return contents.vouchers().values().stream().map(Voucher::id).sorted().toList();
    }

    /** All loaded bundle ids, sorted. */
    public List<String> bundleIds() {
        return contents.bundles().values().stream().map(VoucherBundle::id).sorted().toList();
    }

    public Collection<VoucherCode> codes() {
        return List.copyOf(contents.codes().values());
    }

    /**
     * One code for each code file that has a code registered, plus every code registered without a file. The codes
     * of one file share every setting but the code itself, so this describes the configured codes without counting a
     * pool once per code.
     */
    public List<VoucherCode> codeDefinitions() {
        Contents current = contents;
        Map<String, VoucherCode> byFile = new LinkedHashMap<>();
        List<VoucherCode> definitions = new ArrayList<>();
        for (Map.Entry<String, VoucherCode> entry : current.codes().entrySet()) {
            String file = current.codeFiles().get(entry.getKey());
            if (file == null) {
                definitions.add(entry.getValue());
            } else {
                byFile.putIfAbsent(file, entry.getValue());
            }
        }
        definitions.addAll(byFile.values());
        return definitions;
    }

    /** The ids of the loaded code files, sorted, pools with no codes included. */
    public List<String> codeFileIds() {
        return contents.files().keySet().stream().sorted().toList();
    }

    /** Whether a code file with exactly this id is loaded. */
    public boolean hasCodeFile(String fileId) {
        return contents.files().containsKey(fileId);
    }

    /**
     * Every code the code file {@code fileId} lists, including those another file's code answers to; empty when no
     * such file is loaded.
     */
    public Collection<VoucherCode> listedCodes(String fileId) {
        FileCodes file = contents.files().get(fileId);
        return file == null ? List.of() : file.listed().values();
    }

    /** The file name of the loaded code file {@code fileId}, or {@code null} when none is loaded. */
    @Nullable
    public String codeFileName(String fileId) {
        FileCodes file = contents.files().get(fileId);
        return file == null ? null : file.fileName();
    }

    /** The id of the code file that registered the code with this key, or {@code null} when none did. */
    @Nullable
    public String codeFile(String key) {
        return contents.codeFiles().get(key);
    }

    /** Whether any loaded code file lists its codes under {@code codes:}. */
    public boolean anyCodePool() {
        return contents.files().values().stream().anyMatch(FileCodes::pool);
    }

    /** All loaded vouchers, in no particular order. */
    public Collection<Voucher> vouchers() {
        return List.copyOf(contents.vouchers().values());
    }

    public int voucherCount() {
        return contents.vouchers().size();
    }

    /** The number of codes players can type; every code a pool lists counts. */
    public int codeCount() {
        return contents.codes().size();
    }

    /** The number of loaded code files, pools with no codes included. */
    public int codeFileCount() {
        return contents.files().size();
    }

    public int bundleCount() {
        return contents.bundles().size();
    }

    /** Drops every voucher, code and bundle in one step. */
    public synchronized void clear() {
        contents = new Contents();
    }

    /**
     * Replaces every voucher, code and bundle with those of {@code loaded}, in one step. Later changes to
     * {@code loaded} do not reach this registry.
     */
    public void replaceWith(VoucherRegistry loaded) {
        Contents next;
        synchronized (loaded) {
            next = loaded.contents.copy();
        }
        synchronized (this) {
            contents = next;
        }
    }

    private static boolean isAscii(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) >= 0x80) {
                return false;
            }
        }
        return true;
    }
}
