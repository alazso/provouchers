package so.alaz.provouchers.platform;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.zip.GZIPInputStream;

/** Searches the serialized form of an item, as {@code ItemStack#serializeAsBytes} writes it, for text. */
public final class ItemBytes {

    private static final int GZIP_MAGIC_FIRST = 0x1f;
    private static final int GZIP_MAGIC_SECOND = 0x8b;

    private ItemBytes() {
    }

    /**
     * Whether {@code serialized} holds any of {@code texts} as ASCII bytes. Gzip-compressed data, the form Paper
     * writes, is searched after decompression; any other data is searched as it is. NBT stores the keys of every
     * compound, including the custom data and entity or block data of items nested at any depth, as plain bytes.
     *
     * @throws IllegalArgumentException if the data starts as gzip but cannot be decompressed
     */
    public static boolean contains(byte[] serialized, Collection<String> texts) {
        String data = new String(decompressed(serialized), StandardCharsets.ISO_8859_1);
        for (String text : texts) {
            if (data.contains(text)) {
                return true;
            }
        }
        return false;
    }

    private static byte[] decompressed(byte[] serialized) {
        boolean gzip = serialized.length >= 2
            && (serialized[0] & 0xff) == GZIP_MAGIC_FIRST && (serialized[1] & 0xff) == GZIP_MAGIC_SECOND;
        if (!gzip) {
            return serialized;
        }
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(serialized))) {
            return in.readAllBytes();
        } catch (IOException ex) {
            throw new IllegalArgumentException("Item data is not valid gzip", ex);
        }
    }
}
