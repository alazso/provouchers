package so.alaz.provouchers;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code toLowerCase()} and {@code toUpperCase()} without a locale follow the server's default locale, which on a
 * Turkish or Azerbaijani server maps I and i to dotless and dotted forms that no other text matches.
 */
class LocaleIndependentCaseTest {

    private static final Pattern DEFAULT_LOCALE_CASE = Pattern.compile("\\.to(Lower|Upper)Case\\(\\)");

    @Test
    void mainSourcesConvertCaseWithAnExplicitLocale() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path root : List.of(Path.of("src", "main", "java"), Path.of("provouchers-api", "src", "main", "java"))) {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                    List<String> lines = Files.readAllLines(file);
                    for (int i = 0; i < lines.size(); i++) {
                        if (DEFAULT_LOCALE_CASE.matcher(lines.get(i)).find()) {
                            offenders.add(file + ":" + (i + 1));
                        }
                    }
                }
            }
        }
        assertThat(offenders).isEmpty();
    }
}
