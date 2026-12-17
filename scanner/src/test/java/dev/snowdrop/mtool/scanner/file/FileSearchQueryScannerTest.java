package dev.snowdrop.mtool.scanner.file;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import dev.snowdrop.mtool.model.analyze.Config;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.analyze.match.FileContentMatch;
import dev.snowdrop.mtool.model.analyze.match.Location;
import dev.snowdrop.mtool.model.analyze.match.Position;
import dev.snowdrop.mtool.model.parser.Query;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * Query properties.key with the file-search scanner: the lines of the application properties starting with the key.
 */
class FileSearchQueryScannerTest {

    private static final String PROPERTIES = "src/main/resources/application.properties";

    @TempDir
    Path app;

    private final FileSearchQueryScanner scanner = new FileSearchQueryScanner();

    private List<FileContentMatch> query(String key) {
        Config config = new Config(app.toString(), null, null, null, false, null, "file-search", null);
        List<Result> results = scanner.scansCodeFor(config, new Query("properties", "key", "find", Map.of("value", key)));
        results.forEach(r -> {
            assertEquals("properties-key", r.id());
            assertEquals("file-search", r.scannerType());
        });
        return results.stream().map(r -> assertInstanceOf(FileContentMatch.class, r.result())).toList();
    }

    @Test
    void propertiesKey() throws IOException {
        Path file = app.resolve(PROPERTIES);
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                server.port=8080
                spring.datasource.url=jdbc:mysql://127.0.0.1:3306/todo
                  spring.datasource.username=root
                spring.jpa.show-sql=true
                """);

        List<FileContentMatch> matches = query("spring.datasource.*");

        // The key found ('*' matches the rest of the key), the line trimmed, the location relative to the application: start and end (exclusive) of the key
        assertEquals(List.of(
                new FileContentMatch(new Location(PROPERTIES, new Position(2, 1), new Position(2, 22),
                        "spring.datasource.url", "spring.datasource.url=jdbc:mysql://127.0.0.1:3306/todo")),
                new FileContentMatch(new Location(PROPERTIES, new Position(3, 3), new Position(3, 29),
                        "spring.datasource.username", "spring.datasource.username=root"))),
                matches);
        assertEquals(PROPERTIES + ":2:1 | spring.datasource.url=jdbc:mysql://127.0.0.1:3306/todo",
                matches.get(0).toString());
    }

    @Test
    void keyPattern() {
        // The dots are literal: 'spring.datasource' does not match 'springXdatasource'
        assertEquals("\\Qspring.datasource.\\E[^=:\\s]*", FileSearchQueryScanner.keyPattern("spring.datasource.*"));
        assertEquals("\\Qserver.port\\E", FileSearchQueryScanner.keyPattern("server.port"));
    }

    @Test
    void noPropertiesFile() {
        assertEquals(List.of(), query("spring.datasource.*"));
    }
}
