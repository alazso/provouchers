package so.alaz.provouchers.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.comments.CommentLine;
import org.yaml.snakeyaml.comments.CommentType;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Reads and writes YAML documents with their comments kept. */
public final class Yaml {

    private static final String BYTE_ORDER_MARK = "﻿";

    private Yaml() {
    }

    /**
     * Parses YAML bytes with comments kept, so the document can be saved again without losing them. Its line width
     * is {@link Integer#MAX_VALUE}, so saving it writes every text without a line break on one line, whatever its
     * length. A {@link YamlConfiguration} is not thread-safe: every callback parses its own.
     *
     * <p>Decoding is strict. A lossy decoder would turn every byte that is not UTF-8 into U+FFFD, and saving
     * would then write those replacement characters over the comments and values they came from.
     *
     * @param fileName the file the bytes come from, as the error message names it
     * @throws IOException when the bytes are not UTF-8
     */
    public static YamlConfiguration parse(byte[] content, String fileName)
        throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().parseComments(true);
        yaml.options().width(Integer.MAX_VALUE);
        yaml.loadFromString(decode(content, fileName));
        return yaml;
    }

    /**
     * The comments above the top-level key {@code key} of a YAML text, one string per line and {@code null} for a
     * blank line, as {@link YamlConfiguration#getComments} gives them; or {@code null} when the text is not a
     * mapping with that key. It also finds a key with no value, such as {@code codes:} with nothing under it, which
     * {@link YamlConfiguration} drops together with its comments.
     */
    static @Nullable List<String> rootKeyComments(String text, String key) {
        LoaderOptions options = new LoaderOptions();
        options.setProcessComments(true);
        options.setMaxAliasesForCollections(Integer.MAX_VALUE);
        options.setCodePointLimit(Integer.MAX_VALUE);
        options.setNestingDepthLimit(100);
        Node root;
        try {
            root = new org.yaml.snakeyaml.Yaml(options).compose(
                new StringReader(text.startsWith(BYTE_ORDER_MARK) ? text.substring(1) : text));
        } catch (RuntimeException | StackOverflowError ex) {
            return null;
        }
        if (!(root instanceof MappingNode mapping)) {
            return null;
        }
        List<NodeTuple> entries = mapping.getValue();
        for (int i = 0; i < entries.size(); i++) {
            if (!(entries.get(i).getKeyNode() instanceof ScalarNode scalar) || !scalar.getValue().equals(key)) {
                continue;
            }
            List<CommentLine> lines = scalar.getBlockComments() == null ? List.of() : scalar.getBlockComments();
            if (i == 0 && mapping.getBlockComments() == null) {
                // YamlConfiguration reads the first key's comments up to the last blank line as the header.
                int lastBlank = -1;
                for (int line = 0; line < lines.size(); line++) {
                    if (lines.get(line).getCommentType() == CommentType.BLANK_LINE) {
                        lastBlank = line;
                    }
                }
                lines = lines.subList(lastBlank + 1, lines.size());
            }
            List<String> comments = new ArrayList<>();
            for (CommentLine line : lines) {
                String value = line.getValue();
                comments.add(line.getCommentType() == CommentType.BLANK_LINE ? null
                    : value.startsWith(" ") ? value.substring(1) : value);
            }
            return comments;
        }
        return null;
    }

    private static String decode(byte[] content, String fileName) throws IOException {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(content))
                .toString();
        } catch (CharacterCodingException e) {
            throw new IOException(fileName + " is not UTF-8 text. Save it as UTF-8 and try again.", e);
        }
    }

    /**
     * Encodes an emitted document with the line endings and the leading byte order mark of the file it replaces.
     * YAML emission always writes LF and no byte order mark, which would otherwise rewrite every line of a file saved
     * with CRLF and drop the mark of a file that starts with one.
     */
    public static byte[] encodeLike(String yaml, byte[] original) {
        String text = usesCarriageReturns(original) ? yaml.replace("\r\n", "\n").replace("\n", "\r\n") : yaml;
        if (startsWithByteOrderMark(original) && !text.startsWith(BYTE_ORDER_MARK)) {
            text = BYTE_ORDER_MARK + text;
        }
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static boolean startsWithByteOrderMark(byte[] content) {
        return content.length >= 3 && (content[0] & 0xFF) == 0xEF && (content[1] & 0xFF) == 0xBB
            && (content[2] & 0xFF) == 0xBF;
    }

    /** Whether most of the line breaks in {@code content} are CRLF. */
    static boolean usesCarriageReturns(byte[] content) {
        int breaks = 0;
        int carriageReturns = 0;
        for (int i = 0; i < content.length; i++) {
            if (content[i] == '\n') {
                breaks++;
                if (i > 0 && content[i - 1] == '\r') {
                    carriageReturns++;
                }
            }
        }
        return carriageReturns * 2 > breaks;
    }
}
