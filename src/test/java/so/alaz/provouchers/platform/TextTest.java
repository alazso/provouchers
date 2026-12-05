package so.alaz.provouchers.platform;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentIteratorType;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import so.alaz.provouchers.util.Placeholders;

import static org.assertj.core.api.Assertions.assertThat;

class TextTest {

    @Test
    void theArgumentTagInsertsTheArgumentAsUnparsedText() {
        String argument = "<red><bold>[Staff]</bold> <click:open_url:'https://example.com'>x";

        Component rendered = new Text().render("<green>by <" + Placeholders.ARG_TAG + ">!", null,
            Placeholder.unparsed(Placeholders.ARG_TAG, argument));

        assertThat(PlainTextComponentSerializer.plainText().serialize(rendered)).isEqualTo("by " + argument + "!");
        for (Component part : rendered.iterable(ComponentIteratorType.DEPTH_FIRST)) {
            assertThat(part.clickEvent()).isNull();
            assertThat(part.decoration(TextDecoration.BOLD)).isNotEqualTo(TextDecoration.State.TRUE);
        }
    }

    @Test
    void renderWithoutTagsParsesMiniMessage() {
        Component rendered = new Text().render("<bold>hi", null);

        assertThat(PlainTextComponentSerializer.plainText().serialize(rendered)).isEqualTo("hi");
        assertThat(rendered.decoration(TextDecoration.BOLD)).isEqualTo(TextDecoration.State.TRUE);
    }
}
