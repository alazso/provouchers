package so.alaz.provouchers.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;
import so.alaz.provouchers.voucher.VoucherCode;
import so.alaz.provouchers.voucher.VoucherRegistry;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/**
 * Makes the code batches of {@code /voucher gencodes}. A batch is a new code file, {@code codes/<batch>.yml}, that
 * holds a template's settings and a {@code codes:} list of new codes, and a text file of the same codes, one per
 * line, under {@code exports/}. Neither file ever replaces one that exists.
 *
 * <p>{@link #create} blocks on file I/O, so it runs off the server thread. One batch is made at a time: a caller
 * runs {@link #create} only after {@link #tryStart} returned {@code true}, and calls {@link #finish} once the batch
 * file is loaded, so the next batch counts its codes as taken.
 */
public final class CodeBatches {

    /** The most codes one batch holds. */
    public static final int MAX_CODES = 10_000;

    private static final DateTimeFormatter EXPORT_TIME =
        DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT).withZone(ZoneOffset.UTC);

    /** The start of the first header line a batch file gets. */
    private static final String STAMP = "Made by /voucher gencodes on ";

    /** The second header line of a batch made from a template. */
    private static final String TEMPLATE_NOTE =
        "Each code has its own use count, so max-uses and uses-per-player apply to each code.";

    /** The start and end of {@link #TEMPLATE_NOTE}, which an owner's edit of the setting names leaves in place. */
    private static final String TEMPLATE_NOTE_START = "Each code has its own use count, so ";
    private static final String TEMPLATE_NOTE_END = " apply to each code.";

    /** The start of the second header line of a batch made without a template. */
    private static final String SKELETON_NOTE = "Add rewards, set enabled: true, then run /voucher reload ";

    /** The comment a batch file gets right above its codes. */
    private static final String CODES_NOTE = "The codes of this batch. Remove one and run /voucher reload to stop it,"
        + " or set enabled: false to stop them all.";

    /** The start and end of {@link #CODES_NOTE}, which an owner's edit of {@code enabled: false} leaves in place. */
    private static final String CODES_NOTE_START = "The codes of this batch. Remove one and run /voucher reload";
    private static final String CODES_NOTE_END = " to stop them all.";

    /** The settings of a batch made without a template. */
    private static final String SKELETON = """
        enabled: false
        max-uses: 1
        uses-per-player: 1
        rewards:
          - "message: <green>Code redeemed!"
        """;

    /** What {@link #create} did. */
    public sealed interface Outcome permits Created, Exists, BadTemplate, Failed {
    }

    /**
     * The batch file was written.
     *
     * @param codes the new codes, in file order
     * @param settings the settings every code of the batch has
     * @param exportFile the export's path under the data folder, such as {@code exports/spring-20270101-120000.txt},
     *     or {@code null} when it could not be written
     * @param exportProblem why the export could not be written, or {@code null} when it was
     * @param templateRedeemable whether the template defines an enabled code of its own, because it has no
     *     {@code codes:} list
     */
    public record Created(List<String> codes, VoucherCode settings, @Nullable String exportFile,
                          @Nullable String exportProblem, boolean templateRedeemable) implements Outcome {

        public Created {
            codes = List.copyOf(codes);
        }
    }

    /** A file named {@code codes/<batch>.yml} exists, and nothing was written. */
    public record Exists() implements Outcome {
    }

    /** The template could not be read or makes no valid code file, and nothing was written. */
    public record BadTemplate(String problem) implements Outcome {
    }

    /** The codes could not be made or the batch file could not be written, and no batch file exists. */
    public record Failed(String problem) implements Outcome {
    }

    private final Path codesFolder;
    private final Path exportsFolder;
    private final VoucherRegistry registry;
    private final CodeGenerator generator;
    private final Clock clock;
    private final IntConsumer onWritten;
    private final AtomicBoolean running = new AtomicBoolean();

    /**
     * @param written is given the number of codes of each batch file written, on the thread that wrote it
     */
    public CodeBatches(File dataFolder, VoucherRegistry registry, CodeGenerator generator, Clock clock,
                       IntConsumer written) {
        this.codesFolder = dataFolder.toPath().resolve("codes");
        this.exportsFolder = dataFolder.toPath().resolve("exports");
        this.registry = registry;
        this.generator = generator;
        this.clock = clock;
        this.onWritten = written;
    }

    /** Whether {@code codes/<batch>.yml} exists. */
    public boolean exists(String batch) {
        return Files.exists(codesFolder.resolve(batch + ".yml"));
    }

    /** Claims the right to make a batch: {@code true} when no other batch is being made. */
    public boolean tryStart() {
        return running.compareAndSet(false, true);
    }

    /** Releases what {@link #tryStart} claimed. */
    public void finish() {
        running.set(false);
    }

    /**
     * Makes {@code amount} codes into the new file {@code codes/<batch>.yml} and writes them to an export file. The
     * batch copies the settings of {@code codes/<template>.yml} and the comments on its keys, without its
     * {@code code:} key or the header lines an earlier batch got, and lists the codes under {@code codes:}, after
     * the comments on the template's {@code codes:} key and the comments that ended the template. Comments between
     * list entries are not kept. Without a template it is a
     * disabled file with one use per code and a placeholder reward. The codes come from the template's
     * {@code generate:} block, and none equals a loaded code ignoring case.
     *
     * @param batch the batch file id, a valid file name
     * @param template the template's file id, or {@code null} for none
     */
    public Outcome create(String batch, int amount, @Nullable String template) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        String sourceId = template == null ? batch : template;
        String loadedName = template == null ? null : registry.codeFileName(template);
        String sourceFileName = loadedName == null ? sourceId + ".yml" : loadedName;
        Path sourceFile = codesFolder.resolve(sourceFileName);
        String sourceName = "codes/" + sourceFileName;
        byte[] original;
        if (template == null) {
            original = SKELETON.getBytes(StandardCharsets.UTF_8);
        } else {
            try {
                original = Files.readAllBytes(sourceFile);
            } catch (IOException ex) {
                return new BadTemplate("cannot read " + sourceName + ": "
                    + ConfigFile.problem(sourceFile.toFile(), ex));
            }
        }
        YamlConfiguration document;
        CodeFile templateCodes;
        Yaml.KeyComments codesComments;
        List<String> codeComments;
        List<String> keys;
        try {
            document = parseTemplate(original, sourceName, new YamlConfiguration().options().parseComments());
            String raw = new String(original, StandardCharsets.UTF_8);
            templateCodes = VoucherParser.parseCodes(document, sourceId, document.isSet("codes") ? "" : raw);
            Yaml.KeyComments read = Yaml.rootKeyComments(raw, "codes", true);
            codesComments = read != null ? read
                : new Yaml.KeyComments(document.getComments("codes"), document.getInlineComments("codes"));
            Yaml.KeyComments codeKey = Yaml.rootKeyComments(raw, "code");
            codeComments = codeKey != null ? codeKey.above() : document.getComments("code");
            List<String> rootKeys = Yaml.rootKeys(raw);
            keys = rootKeys != null ? rootKeys : List.copyOf(document.getKeys(false));
        } catch (VoucherParseException | IOException ex) {
            return new BadTemplate(ex.getMessage());
        } catch (InvalidConfigurationException | RuntimeException | StackOverflowError ex) {
            return new BadTemplate(sourceName + " is not valid YAML: " + ConfigFile.problem(sourceFile.toFile(), ex));
        }

        List<String> codes;
        try {
            codes = generator.generate(amount, templateCodes.generation().prefix(),
                templateCodes.generation().length(), takenCodes());
        } catch (IllegalStateException ex) {
            return new Failed(ex.getMessage());
        }

        String text = batchText(document, codesComments, codeComments, keys, codes, List.of(
            STAMP + now + (template == null ? " without a template" : " from " + sourceName)
                + ": " + codes.size() + " codes.",
            template == null ? SKELETON_NOTE + batch + "." : TEMPLATE_NOTE));
        CodeFile batchFile;
        try {
            YamlConfiguration check = new YamlConfiguration();
            check.loadFromString(text);
            batchFile = VoucherParser.parseCodes(check, batch);
        } catch (InvalidConfigurationException | VoucherParseException ex) {
            return new BadTemplate(ex.getMessage());
        }

        try {
            create(codesFolder.resolve(batch + ".yml"), Yaml.encodeLike(text, original));
        } catch (FileAlreadyExistsException ex) {
            return new Exists();
        } catch (IOException ex) {
            return new Failed("cannot write codes/" + batch + ".yml: " + ex.getMessage());
        }
        onWritten.accept(codes.size());

        String exportName = batch + "-" + EXPORT_TIME.format(now) + ".txt";
        String exportProblem = null;
        try {
            byte[] lines = (String.join("\n", codes) + "\n").getBytes(StandardCharsets.UTF_8);
            create(exportsFolder.resolve(exportName), lines);
        } catch (IOException ex) {
            exportProblem = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
        }
        return new Created(codes, batchFile.settings(), exportProblem == null ? "exports/" + exportName : null,
            exportProblem, template != null && !templateCodes.pool() && templateCodes.settings().enabled());
    }

    /**
     * The template parsed with its comments, or without them when this server reads YAML without comments
     * ({@code commentsByDefault} is {@code false}, as {@code -DPaper.parseYamlCommentsByDefault=false} sets) and only
     * the comment parser rejects it, as a reload of the template then loads it. Either way the document writes
     * comments when saved.
     */
    static YamlConfiguration parseTemplate(byte[] content, String name, boolean commentsByDefault)
        throws IOException, InvalidConfigurationException {
        try {
            return Yaml.parse(content, name);
        } catch (InvalidConfigurationException | RuntimeException ex) {
            if (commentsByDefault) {
                throw ex;
            }
            YamlConfiguration yaml = Yaml.parse(content, name, false);
            yaml.options().parseComments(true);
            return yaml;
        }
    }

    /** Whether a code equals a loaded code, ignoring case. */
    private Predicate<String> takenCodes() {
        Set<String> taken = new HashSet<>();
        for (VoucherCode code : registry.codes()) {
            taken.add(code.code().toLowerCase(Locale.ROOT));
        }
        return code -> taken.contains(code.toLowerCase(Locale.ROOT));
    }

    /**
     * {@code document} with {@code header} before its own header, its {@code code:} key removed, and {@code codes}
     * as the last key, under {@code codesComments}, the comments on the template's {@code codes:} key, and the
     * comments that ended the document. {@code codeComments}, the comments above the template's {@code code:} key,
     * move to the next of {@code keys}, the template's top-level keys in order, that the document holds, or above
     * {@code codes:} when none follows. The lines an earlier batch generated are left out wherever they are.
     */
    static String batchText(YamlConfiguration document, Yaml.KeyComments codesComments, List<String> codeComments,
                            List<String> keys, List<String> codes, List<String> header) {
        for (String key : document.getKeys(false)) {
            List<String> above = document.getComments(key);
            List<String> kept = withoutGenerated(above);
            if (kept.size() != above.size()) {
                document.setComments(key, kept);
            }
        }
        List<String> comments = trimBlankLines(withoutGenerated(codesComments.above()));
        List<String> moved = withoutGenerated(codeComments);
        if (!moved.isEmpty()) {
            String next = keyAfterCode(document, keys);
            if (next != null) {
                List<String> merged = new ArrayList<>(moved);
                merged.addAll(document.getComments(next));
                document.setComments(next, withoutDoubleBlankLines(merged));
            } else {
                comments = joinParagraphs(trimBlankLines(moved), comments);
            }
        }
        comments = joinParagraphs(comments, trimBlankLines(withoutGenerated(document.options().getFooter())));
        comments = joinParagraphs(comments, List.of(CODES_NOTE));
        document.options().setFooter(List.of());
        document.set("code", null);
        document.set("codes", null);
        document.set("codes", codes);
        document.setComments("codes", comments);
        document.setInlineComments("codes", codesComments.inline());
        String first = document.getKeys(false).iterator().next();
        List<String> firstComments = document.getComments(first);
        if (!firstComments.isEmpty() && isBlankLine(firstComments.getFirst())) {
            List<String> trimmed = new ArrayList<>(firstComments);
            while (!trimmed.isEmpty() && isBlankLine(trimmed.getFirst())) {
                trimmed.removeFirst();
            }
            document.setComments(first, trimmed);
        }
        List<String> own = trimBlankLines(withoutGenerated(document.options().getHeader()));
        document.options().setHeader(joinParagraphs(header, own));
        return document.saveToString();
    }

    /**
     * The first of {@code keys} after {@code code} that {@code document} holds, other than {@code codes}, or
     * {@code null} when none follows.
     */
    private static @Nullable String keyAfterCode(YamlConfiguration document, List<String> keys) {
        int code = keys.indexOf("code");
        if (code < 0) {
            return null;
        }
        for (String key : keys.subList(code + 1, keys.size())) {
            if (!key.equals("code") && !key.equals("codes") && document.contains(key)) {
                return key;
            }
        }
        return null;
    }

    /** {@code lines} with each run of blank lines shortened to one. */
    private static List<String> withoutDoubleBlankLines(List<String> lines) {
        List<String> kept = new ArrayList<>();
        for (String line : lines) {
            if (!isBlankLine(line) || kept.isEmpty() || !isBlankLine(kept.getLast())) {
                kept.add(line);
            }
        }
        return kept;
    }

    /** {@code first} and {@code second} with one blank line between them when both have lines. */
    private static List<String> joinParagraphs(List<String> first, List<String> second) {
        List<String> joined = new ArrayList<>(first);
        if (!first.isEmpty() && !second.isEmpty()) {
            joined.add(null);
        }
        joined.addAll(second);
        return joined;
    }

    /**
     * {@code lines} without the lines a batch generates (its stamp, its note and the line above its codes), and
     * without the blank lines that leaves at the start, at the end or next to another blank line. The other lines
     * stay in order.
     */
    private static List<String> withoutGenerated(List<String> lines) {
        List<String> kept = new ArrayList<>();
        boolean removed = false;
        for (String line : lines) {
            if (isGenerated(line)) {
                removed = true;
            } else if (!removed || !isBlankLine(line) || !kept.isEmpty() && !isBlankLine(kept.getLast())) {
                removed &= isBlankLine(line);
                kept.add(line);
            }
        }
        while (removed && !kept.isEmpty() && isBlankLine(kept.getLast())) {
            kept.removeLast();
        }
        return kept;
    }

    private static boolean isGenerated(@Nullable String line) {
        if (line == null) {
            return false;
        }
        String text = line.strip();
        return text.startsWith(STAMP) || text.startsWith(SKELETON_NOTE)
            || text.startsWith(TEMPLATE_NOTE_START) && text.endsWith(TEMPLATE_NOTE_END)
            || text.startsWith(CODES_NOTE_START) && text.endsWith(CODES_NOTE_END);
    }

    private static boolean isBlankLine(@Nullable String line) {
        return line == null;
    }

    /** {@code lines} without the blank lines at its start and end. */
    private static List<String> trimBlankLines(List<String> lines) {
        int start = 0;
        int end = lines.size();
        while (start < end && isBlankLine(lines.get(start))) {
            start++;
        }
        while (end > start && isBlankLine(lines.get(end - 1))) {
            end--;
        }
        return new ArrayList<>(lines.subList(start, end));
    }

    /**
     * Writes a new file and never replaces one, as Taffy's {@code AtomicWriter.create} does: the bytes go to
     * {@code <file>.tmp}, are flushed to the device, and the file is then given its name with a hard link, which
     * the file system refuses when the name is taken. Without hard links the temporary file is moved to the name
     * without replacing. A temporary file that cannot be deleted afterwards is left in place.
     *
     * @throws FileAlreadyExistsException when {@code file} exists
     * @throws IOException when {@code file} was not created
     */
    static void create(Path file, byte[] content) throws IOException {
        Path target = file.toAbsolutePath();
        if (Files.exists(target) || Files.isSymbolicLink(target)) {
            throw new FileAlreadyExistsException(target.toString());
        }
        Files.createDirectories(target.getParent());
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        Files.deleteIfExists(temporary);
        try {
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE)) {
                ByteBuffer bytes = ByteBuffer.wrap(content);
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
                channel.force(true);
            }
            try {
                Files.createLink(target, temporary);
            } catch (FileAlreadyExistsException taken) {
                throw taken;
            } catch (IOException | UnsupportedOperationException noHardLinks) {
                Files.move(temporary, target);
            }
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException ignored) {
                // A failed delete leaves the temporary file, which the next write to this name deletes first.
            }
        }
    }
}
