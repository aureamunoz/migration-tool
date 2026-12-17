package dev.snowdrop.mtool.tests.scanner.file;

import dev.snowdrop.mtool.model.analyze.match.FileContentMatch;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PropertiesFileSearchTest extends AbstractFileSearchTest {

    @Test
    @DisplayName("Should find the spring properties for datasource in application.properties")
    void testContentSearchForSpringProperty() {
        // Search Pattern: Lines starting with: spring.datasource OR spring.jpa
        String regex = "^\\s*(spring\\.datasource).*$";

        List<FileContentMatch> results = contentSearcher.findPropertiesMatches(applicationPath, "properties", regex);

        // Expect: spring.datasource (Lines 5 - 8)
        assertThat(results).hasSize(4);

        // Verify line numbers and content
        assertThat(results).extracting(r -> r.location().start().line()).containsExactly(5, 6, 7, 8);

        // The text and the position are the ones of the group of the regex: the key, not the whole line
        assertThat(results).extracting(r -> r.location().text()).containsOnly("spring.datasource");
        assertThat(results).extracting(r -> r.location().start().column()).containsOnly(1);

        assertThat(results).extracting(r -> r.location().lineContent()).contains(
                "spring.datasource.url=jdbc:mysql://127.0.0.1:3306/todo", "spring.datasource.username=root",
                "spring.datasource.password=root", "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver");
    }

}