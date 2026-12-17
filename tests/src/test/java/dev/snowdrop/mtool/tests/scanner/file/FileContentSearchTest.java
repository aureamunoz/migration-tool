package dev.snowdrop.mtool.tests.scanner.file;

import dev.snowdrop.mtool.model.analyze.match.FileContentMatch;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FileContentSearchTest extends AbstractFileSearchTest {

    @Test
    @DisplayName("Should find GetMapping annotations in Java file")
    void testContentSearch_ForRequestMapping() {

        String regex = "@GetMapping";
        String fileFilter = "glob:**/*.java";

        List<FileContentMatch> results = contentSearcher.findMatches(applicationPath, fileFilter, regex);

        // Expect: 4 matches in com/todo/app/TaskController.java file
        assertThat(results).hasSize(4);

        assertThat(results).extracting(r -> r.location().start().line()).containsExactly(27, 32, 37, 43);

        // Verify the matched text is exactly the pattern
        assertThat(results).extracting(r -> r.location().text()).containsOnly("@GetMapping");
        // The end is exclusive: the column after the text
        assertThat(results).allSatisfy(r -> assertThat(r.location().end().column() - r.location().start().column())
                .isEqualTo("@GetMapping".length()));

        // Verify the file path is correct: relative to the application
        assertThat(results.get(0).location().file()).endsWith("/TaskController.java").startsWith("src/main/java/");
    }

    @Test
    @DisplayName("Should return empty list if file filter finds no files")
    void testContentSearch_NoFilesFound() {
        String regex = ".*";
        String fileFilter = "glob:**/missing.xml";

        List<FileContentMatch> results = contentSearcher.findMatches(applicationPath, fileFilter, regex);
        assertThat(results).isEmpty();
    }
}