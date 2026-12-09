package so.alaz.provouchers.platform;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Whether {@link ItemBytes#contains} finds text in serialized item data. */
class ItemBytesTest {

    private static final List<String> KEYS = List.of("provouchers:voucher_id", "provouchers:uid");

    @Test
    void findsAKeyInCompressedData() throws IOException {
        byte[] data = gzip("\n\u0000\u0016provouchers:voucher_id\u0000\u0005crate");

        assertThat(ItemBytes.contains(data, KEYS)).isTrue();
    }

    @Test
    void findsAnyOfTheKeys() throws IOException {
        byte[] data = gzip("components\u0000\u000fprovouchers:uid\u0000$abc");

        assertThat(ItemBytes.contains(data, KEYS)).isTrue();
    }

    @Test
    void findsNothingInDataWithoutTheKeys() throws IOException {
        byte[] data = gzip("minecraft:shulker_box minecraft:container provouchers:given_at");

        assertThat(ItemBytes.contains(data, KEYS)).isFalse();
    }

    @Test
    void searchesUncompressedDataAsItIs() {
        byte[] data = "{\"custom_data\":\"{\\\"provouchers:uid\\\":\\\"abc\\\"}\"}".getBytes(StandardCharsets.UTF_8);

        assertThat(ItemBytes.contains(data, KEYS)).isTrue();
        assertThat(ItemBytes.contains(new byte[0], KEYS)).isFalse();
    }

    @Test
    void refusesDataThatStartsAsGzipButIsCut() throws IOException {
        byte[] whole = gzip("provouchers:voucher_id");
        byte[] cut = Arrays.copyOf(whole, 6);

        assertThatThrownBy(() -> ItemBytes.contains(cut, KEYS)).isInstanceOf(IllegalArgumentException.class);
    }

    private static byte[] gzip(String text) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(text.getBytes(StandardCharsets.ISO_8859_1));
        }
        return out.toByteArray();
    }
}
