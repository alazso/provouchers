package so.alaz.provouchers.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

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
