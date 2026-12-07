package so.alaz.provouchers.locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class MessagesTest {

    private static final String TAB_PROBLEM =
        "found character '\\t(TAB)' that cannot start any token. (Do not use \\t(TAB) for indentation)";

    @TempDir
    Path dir;

    @Test
    void resolvesBundledEnglishAndFillsPlaceholders() {
        Messages messages = new Messages(dir.toFile(), "en", false);
        assertThat(messages.getForLocale(null, "redeem.cooldown", "seconds", 5))
            .isEqualTo("<red>You must wait 5s before redeeming this again.");
    }

    @Test
    void substitutesPrefixToken() {
        Messages messages = new Messages(dir.toFile(), "en", false);
        String out = messages.getForLocale(null, "command.give.success",
            "amount", 2, "voucher", "vip", "target", "Steve");
        assertThat(out).contains("ProVouchers").contains("Gave <yellow>2x").contains("vip").contains("Steve");
    }

    @Test
    void unknownKeyReturnsVisibleMarker() {
        Messages messages = new Messages(dir.toFile(), "en", false);
        assertThat(messages.getForLocale(null, "no.such.key")).isEqualTo("<red>missing:no.such.key");
    }

    @Test
    void perPlayerServesClientLanguageThenFallsBackToEnglishPerKey() throws Exception {
        Path lang = dir.resolve("lang");
        Files.createDirectories(lang);
        Files.writeString(lang.resolve("de.yml"), "redeem:\n  expired: \"<red>Abgelaufen.\"\n");

        Messages messages = new Messages(dir.toFile(), "en", true);

        assertThat(messages.getForLocale(Locale.GERMAN, "redeem.expired")).isEqualTo("<red>Abgelaufen.");
        assertThat(messages.getForLocale(Locale.GERMAN, "redeem.unredeemable"))
            .isEqualTo("<red>This voucher cannot be redeemed.");
    }

    @Test
    void perPlayerOffUsesDefaultRegardlessOfClientLanguage() throws Exception {
        Path lang = dir.resolve("lang");
        Files.createDirectories(lang);
        Files.writeString(lang.resolve("de.yml"), "redeem:\n  expired: \"<red>Abgelaufen.\"\n");

        Messages messages = new Messages(dir.toFile(), "en", false);

        assertThat(messages.getForLocale(Locale.GERMAN, "redeem.expired"))
            .isEqualTo("<red>This voucher has expired.");
    }

    @Test
    void aLanguageFileThatIsNotValidYamlAtStartupIsReportedAndLeftOut() throws Exception {
        Path lang = dir.resolve("lang");
        Files.createDirectories(lang);
        Files.writeString(lang.resolve("de.yml"), "redeem:\n\texpired: \"<red>Abgelaufen.\"\n");
        Files.writeString(lang.resolve("fr.yml"), "redeem:\n  expired: \"<red>Expiré.\"\n");

        Messages messages = new Messages(dir.toFile(), "de", true);

        assertThat(messages.startupProblems()).containsExactly("lang/de.yml is not valid YAML: " + TAB_PROBLEM
            + " at line 2, column 1");
        assertThat(messages.loadedLanguages()).containsExactly("fr");
        assertThat(messages.getForLocale(null, "redeem.expired")).isEqualTo("<red>This voucher has expired.");
        assertThat(messages.getForLocale(Locale.FRENCH, "redeem.expired")).isEqualTo("<red>Expiré.");
    }

    @Test
    void aReloadKeepsTheMessagesOfALanguageWhoseFileBrokeAndReportsIt() throws Exception {
        Path lang = dir.resolve("lang");
        Files.createDirectories(lang);
        Path de = Files.writeString(lang.resolve("de.yml"), "redeem:\n  expired: \"<red>Abgelaufen.\"\n");
        Messages messages = new Messages(dir.toFile(), "de", false);
        assertThat(messages.startupProblems()).isEmpty();

        Files.writeString(de, "redeem:\n  expired: \"<red>Neu.\n");
        Files.writeString(lang.resolve("nl.yml"), "redeem:\n\texpired: x\n");

        assertThat(messages.reload()).containsExactly(
            "lang/de.yml is not valid YAML: found unexpected end of stream at line 3, column 1",
            "lang/nl.yml is not valid YAML: " + TAB_PROBLEM + " at line 2, column 1");
        assertThat(messages.getForLocale(null, "redeem.expired")).isEqualTo("<red>Abgelaufen.");
        assertThat(messages.loadedLanguages()).containsExactly("de");

        Files.writeString(de, "redeem:\n  expired: \"<red>Neu.\"\n");
        Files.delete(lang.resolve("nl.yml"));

        assertThat(messages.reload()).isEmpty();
        assertThat(messages.getForLocale(null, "redeem.expired")).isEqualTo("<red>Neu.");
    }

    @Test
    void aLanguageFileThatCannotBeReadIsReported() throws Exception {
        Path lang = dir.resolve("lang");
        Files.createDirectories(lang.resolve("pl.yml"));

        Messages messages = new Messages(dir.toFile(), "pl", false);

        assertThat(messages.startupProblems()).singleElement().asString().startsWith("cannot read lang/pl.yml: ");
        assertThat(messages.loadedLanguages()).isEmpty();
    }

    @Test
    void readsALanguageFileThatStartsWithAByteOrderMark() throws Exception {
        Path lang = dir.resolve("lang");
        Files.createDirectories(lang);
        Files.writeString(lang.resolve("de.yml"), "﻿redeem:\n  expired: \"<red>Abgelaufen.\"\n");

        Messages messages = new Messages(dir.toFile(), "de", false);

        assertThat(messages.startupProblems()).isEmpty();
        assertThat(messages.getForLocale(null, "redeem.expired")).isEqualTo("<red>Abgelaufen.");
    }

    @Test
    void skipsLanguageFilesWhoseNameStartsWithADot() throws Exception {
        Path lang = dir.resolve("lang");
        Files.createDirectories(lang);
        Files.writeString(lang.resolve("de.yml"), "redeem:\n  expired: \"<red>Abgelaufen.\"\n");
        Files.writeString(lang.resolve("._de.yml"), "redeem:\n  expired: \"<red>x\"\n");

        Messages messages = new Messages(dir.toFile(), "en", true);

        assertThat(messages.loadedLanguages()).containsExactly("de");
    }
}
