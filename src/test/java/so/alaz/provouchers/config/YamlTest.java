package so.alaz.provouchers.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link Yaml#rootKeyComments}, which reads a top-level key as {@code YamlConfiguration} reads the root. */
class YamlTest {

    @Test
    void findsAKeyThatAMergeKeyBringsIntoTheRoot() {
        assertThat(Yaml.rootKeyComments("<<: {codes: }\nmax-uses: 1\n", "codes")).isNotNull();
        assertThat(Yaml.rootKeyComments("base: &b {codes: }\n<<: *b\n", "codes")).isNotNull();
        assertThat(Yaml.rootKeyComments("base: {codes: }\n", "codes")).isNull();
    }

    @Test
    void ofDuplicateKeysReadsTheLast() {
        Yaml.KeyComments comments = Yaml.rootKeyComments("""
            max-uses: 1
            # first
            codes: [A]
            # second
            codes:   # last
            """, "codes");

        assertThat(comments).isNotNull();
        assertThat(comments.above()).containsExactly("second");
        assertThat(comments.inline()).containsExactly("last");
    }

    @Test
    void keepsTheInlineCommentOfAKeyWithNoValue() {
        Yaml.KeyComments bare = Yaml.rootKeyComments("max-uses: 1\n# above\ncodes:   # note\n", "codes");

        assertThat(bare).isNotNull();
        assertThat(bare.above()).containsExactly("above");
        assertThat(bare.inline()).containsExactly("note");
    }

    @Test
    void readsTheCommentsOfAKeyWithAValueAsYamlConfigurationDoes() throws Exception {
        for (String text : List.of(
            "max-uses: 1\n# above\ncodes:   # note\n- A\n- B\n",
            "max-uses: 1\n# above\ncodes: [A]   # note\n",
            "max-uses: 1\n# above\ncodes: A   # note\n",
            "max-uses: 1\n# above\ncodes: &a [A]   # note\n",
            "max-uses: 1\n# above\ncodes:   # note\n  a: 1\n")) {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(text);

            Yaml.KeyComments comments = Yaml.rootKeyComments(text, "codes");

            assertThat(comments).as(text).isNotNull();
            assertThat(comments.above()).as(text).isEqualTo(yaml.getComments("codes"));
            assertThat(comments.inline()).as(text).isEqualTo(yaml.getInlineComments("codes"));
        }
    }

    @Test
    void givesTheFirstKeyOnlyTheCommentsAfterTheHeader() {
        Yaml.KeyComments comments = Yaml.rootKeyComments("# header\n\n# above\ncodes:\nmax-uses: 1\n", "codes");

        assertThat(comments).isNotNull();
        assertThat(comments.above()).containsExactly("above");
    }

    @Test
    void readsTheCommentAfterAFlowValueOnlyWhenAsked() {
        for (String value : List.of("[]", "[A, B]", "{a: 1}")) {
            String text = "max-uses: 1\ncodes: " + value + "   # note\n";

            assertThat(Yaml.rootKeyComments(text, "codes", true).inline()).as(value).containsExactly("note");
            assertThat(Yaml.rootKeyComments(text, "codes").inline()).as(value).isEmpty();
        }
        assertThat(Yaml.rootKeyComments("codes: # key\n- A\n", "codes", true).inline()).containsExactly("key");
        assertThat(Yaml.rootKeyComments("codes: &c []   # note\n", "codes", true).inline()).containsExactly("note");
        assertThat(Yaml.rootKeyComments("retired: &old [A]   # retired\ncodes: *old\n", "codes", true).inline())
            .isEmpty();
        assertThat(Yaml.rootKeyComments("codes: &c []   # first\ncodes: *c\n", "codes", true).inline()).isEmpty();
    }

    @Test
    void listsTheRootKeysInOrderWithTheLastOfDuplicatesAndTheKeysWithNoValue() {
        assertThat(Yaml.rootKeys("b: 1\na: 2\ncode:\nb: 3\n")).containsExactly("a", "code", "b");
        assertThat(Yaml.rootKeys("- a\n")).isNull();
    }

    @Test
    void parsesWithoutCommentsAYamlTheCommentParserRejects() throws Exception {
        byte[] content = "--- # Spring sale codes\ncodes: []\nmax-uses: 1\n".getBytes(StandardCharsets.UTF_8);

        YamlConfiguration yaml = Yaml.parse(content, "spring.yml", false);

        assertThat(yaml.getInt("max-uses")).isEqualTo(1);
        assertThat(yaml.isSet("codes")).isTrue();
    }

    @Test
    void readsATextWhoseCommentsSnakeYamlCannotParseWithoutThem() {
        Yaml.KeyComments comments = Yaml.rootKeyComments("--- # start\ncodes:\nmax-uses: 1\n", "codes");

        assertThat(comments).isNotNull();
        assertThat(comments.above()).isEmpty();
        assertThat(comments.inline()).isEmpty();
    }
}
