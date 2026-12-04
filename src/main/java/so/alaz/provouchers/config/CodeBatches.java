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

    /** The start of the second header line of a batch made without a template. */
    private static final String SKELETON_NOTE = "Add rewards, set enabled: true, then run /voucher reload ";

    /** The comment a batch file gets right above its codes. */
    private static final String CODES_NOTE = "The codes of this batch. Remove one and run /voucher reload to stop it,"
        + " or set enabled: false to stop them all.";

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
        Path sourceFile = codesFolder.resolve(sourceId + ".yml");
        String sourceName = "codes/" + sourceId + ".yml";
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
        List<String> codesComments;
        try {
            document = Yaml.parse(original, sourceName);
            String text = document.isSet("codes") ? "" : new String(original, StandardCharsets.UTF_8);
            templateCodes = VoucherParser.parseCodes(document, sourceId, text);
            List<String> bareKeyComments = Yaml.rootKeyComments(text, "codes");
            codesComments = document.isSet("codes") ? document.getComments("codes")
                : bareKeyComments == null ? List.of() : bareKeyComments;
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

        String text = batchText(document, codesComments, codes, List.of(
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

    /** Whether a code equals a loaded code, ignoring case. */
    private Predicate<String> takenCodes() {
        Set<String> taken = new HashSet<>();
        for (VoucherCode code : registry.codes()) {
            taken.add(code.code().toLowerCase(Locale.ROOT));
        }
        return code -> taken.contains(code.toLowerCase(Locale.ROOT));
    }

    /**
     * {@code document} with {@code header} before its own header, less the lines an earlier batch got there, its
     * {@code code:} key removed, and {@code codes} as the last key, after {@code codesComments}, the comments on the
     * document's {@code codes:} key, less the line an earlier batch put there, and the comments that ended the
     * document.
     */
    static String batchText(YamlConfiguration document, List<String> codesComments, List<String> codes,
                            List<String> header) {
        List<String> comments = new ArrayList<>(codesComments);
        if (!comments.isEmpty() && CODES_NOTE.equals(comments.getLast())) {
            comments.removeLast();
            if (!comments.isEmpty() && comments.getLast() == null) {
                comments.removeLast();
            }
        }
        List<String> footer = document.options().getFooter();
        if (!footer.isEmpty()) {
            if (!comments.isEmpty()) {
                comments.add(null);
            }
            comments.addAll(footer);
        }
        if (!comments.isEmpty()) {
            comments.add(null);
        }
        comments.add(CODES_NOTE);
        document.options().setFooter(List.of());
        document.set("code", null);
        document.set("codes", null);
        document.set("codes", codes);
        document.setComments("codes", comments);
        List<String> lines = new ArrayList<>(header);
        List<String> own = new ArrayList<>(document.options().getHeader());
        if (!own.isEmpty() && own.getFirst() != null && own.getFirst().strip().startsWith(STAMP)) {
            own.removeFirst();
            int line = 0;
            while (line < own.size() && own.get(line) != null && !own.get(line).isBlank()) {
                String text = own.get(line).strip();
                if (text.equals(TEMPLATE_NOTE) || text.startsWith(SKELETON_NOTE)) {
                    own.remove(line);
                } else {
                    line++;
                }
            }
            if (line == 0 && !own.isEmpty()) {
                own.removeFirst();
            }
        }
        if (!own.isEmpty()) {
            lines.add(null);
            lines.addAll(own);
        }
        document.options().setHeader(lines);
        return document.saveToString();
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
