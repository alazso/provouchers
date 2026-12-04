package so.alaz.provouchers.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.configuration.file.YamlConstructor;
import org.jetbrains.annotations.Nullable;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.comments.CommentLine;
import org.yaml.snakeyaml.comments.CommentType;
import org.yaml.snakeyaml.nodes.AnchorNode;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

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
        return parse(content, fileName, true);
    }

    /**
     * {@link #parse(byte[], String)}, reading comments only when {@code comments} is {@code true}. SnakeYAML's
     * comment parser rejects some valid YAML, such as a comment after {@code ---}, that loads without comments.
     *
     * @param fileName the file the bytes come from, as the error message names it
     * @throws IOException when the bytes are not UTF-8
     */
    public static YamlConfiguration parse(byte[] content, String fileName, boolean comments)
        throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().parseComments(comments);
        yaml.options().width(Integer.MAX_VALUE);
        yaml.loadFromString(decode(content, fileName));
        return yaml;
    }

    /**
     * The comments on a top-level key, one string per line and {@code null} for a blank line, as
     * {@link YamlConfiguration#getComments} and {@link YamlConfiguration#getInlineComments} give them.
     *
     * @param above  the comment lines above the key
     * @param inline the comment after the key or its value on the same line
     */
    record KeyComments(List<String> above, List<String> inline) {
    }

    /**
     * The comments on the top-level key {@code key} of a YAML text, as {@link YamlConfiguration} reads the root
     * mapping (merge keys applied, the last of duplicate keys kept); or {@code null} when the text is not valid
     * YAML or not a mapping with that key. It also finds a key with no value, such as {@code codes:} with nothing
     * under it, which {@link YamlConfiguration} drops together with its comments. A text whose comments SnakeYAML
     * cannot parse is read without them, and its key then has no comments.
     */
    static @Nullable KeyComments rootKeyComments(String text, String key) {
        return rootKeyComments(text, key, false);
    }

    /**
     * {@link #rootKeyComments(String, String)}; with {@code flowValueInline}, a key whose value is a flow-style list
     * or mapping, such as {@code codes: []   # note}, and that has no inline comment of its own gets the comment
     * after that value, which {@link YamlConfiguration} drops.
     */
    static @Nullable KeyComments rootKeyComments(String text, String key, boolean flowValueInline) {
        MappingNode mapping = flatRoot(text);
        if (mapping == null) {
            return null;
        }
        NodeTuple found = null;
        for (NodeTuple entry : mapping.getValue()) {
            if (entry.getKeyNode() instanceof ScalarNode scalar && scalar.getValue().equals(key)) {
                found = entry;
            }
        }
        if (found == null) {
            return null;
        }
        Node value = found.getValueNode();
        while (value instanceof AnchorNode anchor) {
            value = anchor.getRealNode();
        }
        List<CommentLine> inline = value instanceof MappingNode || value instanceof SequenceNode
            ? found.getKeyNode().getInLineComments() : value.getInLineComments();
        if (flowValueInline && (inline == null || inline.isEmpty()) && isFlow(value)
            && after(value, found.getKeyNode())) {
            inline = value.getInLineComments();
        }
        return new KeyComments(commentText(found.getKeyNode().getBlockComments()), commentText(inline));
    }

    /**
     * The top-level keys of a YAML text in the order {@link YamlConfiguration#getKeys} gives them, with the keys
     * that have no value too; or {@code null} when the text is not valid YAML or not a mapping.
     */
    static @Nullable List<String> rootKeys(String text) {
        MappingNode mapping = flatRoot(text);
        if (mapping == null) {
            return null;
        }
        List<String> keys = new ArrayList<>();
        for (NodeTuple entry : mapping.getValue()) {
            if (entry.getKeyNode() instanceof ScalarNode scalar) {
                keys.add(scalar.getValue());
            }
        }
        return keys;
    }

    /**
     * The root mapping of a YAML text as {@link YamlConfiguration} reads it: the header split from the first key's
     * comments, merge keys applied and the last of duplicate keys kept. A text whose comments SnakeYAML cannot parse
     * is read without them. {@code null} when the text is not valid YAML or not a mapping.
     */
    private static @Nullable MappingNode flatRoot(String text) {
        String body = text.startsWith(BYTE_ORDER_MARK) ? text.substring(1) : text;
        MappingNode mapping = composeRoot(body, true);
        if (mapping == null) {
            mapping = composeRoot(body, false);
        }
        if (mapping == null) {
            return null;
        }
        splitHeader(mapping);
        try {
            new YamlConstructor(loaderOptions(false)).flattenMapping(mapping);
        } catch (RuntimeException | StackOverflowError ex) {
            return null;
        }
        return mapping;
    }

    /** Whether {@code value} is written after {@code key} in the text, and is not an alias of an earlier node. */
    private static boolean after(Node value, Node key) {
        return value.getStartMark() != null && key.getEndMark() != null
            && value.getStartMark().getIndex() >= key.getEndMark().getIndex();
    }

    private static boolean isFlow(Node node) {
        return node instanceof MappingNode mapping && mapping.getFlowStyle() == DumperOptions.FlowStyle.FLOW
            || node instanceof SequenceNode sequence && sequence.getFlowStyle() == DumperOptions.FlowStyle.FLOW;
    }

    private static @Nullable MappingNode composeRoot(String text, boolean comments) {
        try {
            return new org.yaml.snakeyaml.Yaml(loaderOptions(comments)).compose(new StringReader(text))
                instanceof MappingNode mapping ? mapping : null;
        } catch (RuntimeException | StackOverflowError ex) {
            return null;
        }
    }

    /** The loader limits {@link YamlConfiguration} reads files with. */
    private static LoaderOptions loaderOptions(boolean comments) {
        LoaderOptions options = new LoaderOptions();
        options.setProcessComments(comments);
        options.setMaxAliasesForCollections(Integer.MAX_VALUE);
        options.setCodePointLimit(Integer.MAX_VALUE);
        options.setNestingDepthLimit(100);
        return options;
    }

    /**
     * Gives the first key only its comments after the last blank line above it, as {@link YamlConfiguration} reads
     * the lines before as the document's header.
     */
    private static void splitHeader(MappingNode mapping) {
        if (mapping.getBlockComments() != null || mapping.getValue().isEmpty()) {
            return;
        }
        Node first = mapping.getValue().getFirst().getKeyNode();
        List<CommentLine> lines = first.getBlockComments();
        if (lines == null) {
            return;
        }
        int lastBlank = -1;
        for (int line = 0; line < lines.size(); line++) {
            if (lines.get(line).getCommentType() == CommentType.BLANK_LINE) {
                lastBlank = line;
            }
        }
        if (lastBlank != -1) {
            first.setBlockComments(lines.subList(lastBlank + 1, lines.size()));
        }
    }

    private static List<String> commentText(@Nullable List<CommentLine> lines) {
        List<String> comments = new ArrayList<>();
        if (lines != null) {
            for (CommentLine line : lines) {
                String value = line.getValue();
                comments.add(line.getCommentType() == CommentType.BLANK_LINE ? null
                    : value.startsWith(" ") ? value.substring(1) : value);
            }
        }
        return comments;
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
