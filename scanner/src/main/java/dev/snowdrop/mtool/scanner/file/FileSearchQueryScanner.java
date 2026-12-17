package dev.snowdrop.mtool.scanner.file;

import dev.snowdrop.mtool.model.analyze.Config;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.analyze.match.FileContentMatch;
import dev.snowdrop.mtool.model.parser.Query;
import dev.snowdrop.mtool.scanner.QueryScanner;
import org.jboss.logging.Logger;

import java.nio.file.Paths;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Scanner of the content of the files: the query {@code find properties.key is 'spring.datasource.*'} searches the
 * lines of the application properties (application.properties, application.yml, application.yaml) which start with the
 * key. Each line found is a {@link FileContentMatch}, e.g.
 * {@code src/main/resources/application.properties:5:1 | spring.datasource.url=jdbc:mysql://127.0.0.1:3306/todo}.
 *
 * @see FileSearch
 */
public class FileSearchQueryScanner implements QueryScanner {

    private static final Logger logger = Logger.getLogger(FileSearchQueryScanner.class);

    private final FileSearch contentSearcher;

    public FileSearchQueryScanner() {
        contentSearcher = new FileSearch();
    }

    @Override
    public List<Result> executeQueries(Config config, Set<Query> queries) {
        return List.of();
    }

    @Override
    public List<Result> scansCodeFor(Config config, Query query) {
        logger.infof("File search scanner executing for query %s.%s", query.fileType(), query.symbol());

        String regex = String.format("^\\s*(%s).*$", keyPattern(query.keyValues().get("value")));
        String matchId = String.format("%s-%s", query.fileType(), query.symbol());
        return contentSearcher.findPropertiesMatches(Paths.get(config.appPath()), "properties", regex).stream()
                .map(match -> new Result(matchId, getScannerType(), match))
                .toList();
    }

    /**
     * The regular expression of a key: the {@code *} matches the rest of the key (up to the separator of the value),
     * the other characters are literal. E.g. {@code spring.datasource.*} matches the key {@code spring.datasource.url}.
     * A key without {@code *} matches the lines starting with it.
     */
    static String keyPattern(String key) {
        StringBuilder regex = new StringBuilder();
        String[] parts = key.split("\\*", -1);
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                regex.append("[^=:\\s]*");
            }
            if (!parts[i].isEmpty()) {
                regex.append(Pattern.quote(parts[i]));
            }
        }
        return regex.toString();
    }

    @Override
    public String getScannerType() {
        return "file-search";
    }

    @Override
    public boolean supports(Query query) {
        String symbol = query.symbol();
        String fileType = query.fileType();
        return fileType.contains("properties") && symbol.contains("key");
    }
}
