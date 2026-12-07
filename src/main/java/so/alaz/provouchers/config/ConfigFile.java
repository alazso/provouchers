package so.alaz.provouchers.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.reader.ReaderException;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

public final class ConfigFile {

    private ConfigFile() {
    }

    /**
     * Why {@code file} cannot be loaded as YAML, on one line as {@link #problem} gives it, or {@code null} when it
     * loads. A reload checks this before it replaces the settings in effect: {@code JavaPlugin.reloadConfig()}
     * answers a missing or malformed file with an empty configuration, which reads back as every setting at its
     * default.
     */
    public static @Nullable String unreadableReason(File file) {
        try {
            new YamlConfiguration().load(file);
            return null;
        } catch (IOException | InvalidConfigurationException | RuntimeException | StackOverflowError e) {
            return problem(file, e);
        }
    }

    /**
     * The {@code .yml} files in {@code folder}, sorted by name in character-code order (every uppercase letter before
     * every lowercase one), leaving out every name that starts with a dot, such as the {@code ._<name>.yml} files
     * macOS writes beside copied files. Empty when the folder does not exist.
     */
    public static File[] yamlFiles(File folder) {
        File[] files = folder.listFiles((dir, name) -> !name.startsWith(".")
            && name.length() > ".yml".length() && name.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files == null) {
            return new File[0];
        }
        Arrays.sort(files, Comparator.comparing(File::getName));
        return files;
    }

    /**
     * One line naming {@code file} and why loading it failed: {@code cannot read <name>: <problem>} for an I/O
     * failure, {@code <name> is not valid YAML: <problem>} for any other.
     */
    static String describe(File file, Throwable failure) {
        return describe(file.getName(), file, failure);
    }

    /**
     * One line as {@link #describe(File, Throwable)} gives it, naming {@code file} as {@code name}, such as
     * {@code lang/de.yml} for a file in a folder of the data folder.
     */
    public static String describe(String name, File file, Throwable failure) {
        String problem = problem(file, failure);
        return failure instanceof IOException
            ? "cannot read " + name + ": " + problem
            : name + " is not valid YAML: " + problem;
    }

    /**
     * Why loading {@code file} failed with {@code failure}, on one line:
     * <ul>
     *   <li>for a {@link MarkedYAMLException} in its cause chain, the problem SnakeYAML reported, with the 1-based
     *       line and column it points at;</li>
     *   <li>for a {@link ReaderException}, the character YAML does not allow, with the line and column of its first
     *       occurrence in {@code file};</li>
     *   <li>for a {@link StackOverflowError}, which Bukkit raises for a value that refers to itself through an
     *       anchor, that the content nests too deeply;</li>
     *   <li>for another {@link YAMLException}, its message;</li>
     *   <li>otherwise the message, after the exception's class name unless it is an I/O or configuration
     *       failure.</li>
     * </ul>
     */
    static String problem(File file, Throwable failure) {
        if (failure instanceof StackOverflowError) {
            return "it nests too deeply to load, as a value that refers to itself through an anchor does";
        }
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof MarkedYAMLException marked) {
                String problem = marked.getProblem() != null ? marked.getProblem()
                    : marked.getContext() != null ? marked.getContext() : marked.getClass().getSimpleName();
                Mark mark = marked.getProblemMark();
                return oneLine(mark == null ? problem
                    : problem + " at line " + (mark.getLine() + 1) + ", column " + (mark.getColumn() + 1));
            }
            if (current instanceof ReaderException unreadable) {
                return String.format(Locale.ROOT, "contains the character U+%04X", unreadable.getCodePoint())
                    + locate(file, unreadable.getCodePoint()) + ", which YAML does not allow";
            }
        }
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof YAMLException) {
                return message(current);
            }
        }
        return failure instanceof IOException || failure instanceof InvalidConfigurationException
            ? message(failure)
            : failure.getClass().getSimpleName() + ": " + message(failure);
    }

    /**
     * {@code " at line <n>, column <m>"}, both 1-based, for the first {@code codePoint} in {@code file} read as
     * UTF-8, or an empty string when the file cannot be read or does not hold it. SnakeYAML's own position counts
     * from the start of its current read buffer, not the file.
     */
    private static String locate(File file, int codePoint) {
        String text;
        try {
            text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return "";
        }
        int line = 1;
        int column = 0;
        for (int index = 0; index < text.length(); ) {
            int current = text.codePointAt(index);
            index += Character.charCount(current);
            if (current == '\n') {
                line++;
                column = 0;
                continue;
            }
            column++;
            if (current == codePoint) {
                return " at line " + line + ", column " + column;
            }
        }
        return "";
    }

    private static String message(Throwable failure) {
        String message = failure.getMessage();
        return message == null || message.isBlank() ? failure.getClass().getSimpleName() : oneLine(message);
    }

    /** {@code text} with each run of whitespace and control characters replaced by one space. */
    private static String oneLine(String text) {
        return text.replaceAll("[\\s\\p{Cntrl}]+", " ").trim();
    }
}