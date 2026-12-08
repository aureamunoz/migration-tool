package dev.snowdrop.mtool.scanner.application;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import dev.snowdrop.mtool.model.analyze.Config;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.analyze.ScannerType;
import dev.snowdrop.mtool.model.parser.Query;
import dev.snowdrop.mtool.model.application.BuildTool;
import dev.snowdrop.mtool.scanner.QueryScanner;
import org.jboss.logging.Logger;

/**
 * Scanner of the facts about the application, whatever its build file: the queries {@code application.<symbol>}.
 * <ul>
 * <li>{@code find application.buildtool}: the build tool(s) of the project, e.g. {@code Maven:3.9.4}
 * ({@code Maven:unknown} without wrapper), see {@link BuildToolDetector}. Filter by name, case-insensitive:
 * {@code find application.buildtool is 'Maven'}</li>
 * </ul>
 */
public class ApplicationQueryScanner implements QueryScanner {

    private static final Logger logger = Logger.getLogger(ApplicationQueryScanner.class);

    static final String APPLICATION = "application";
    static final String BUILD_TOOL = "buildtool";
    static final String UNKNOWN_VERSION = "unknown";

    @Override
    public String getScannerType() {
        return ScannerType.APPLICATION.label();
    }

    @Override
    public boolean supports(Query query) {
        return APPLICATION.equals(query.fileType()) && BUILD_TOOL.equals(query.symbol());
    }

    @Override
    public List<Result> scansCodeFor(Config config, Query query) {
        if (!supports(query)) {
            return List.of();
        }
        String name = query.keyValues().get("name");
        List<Result> results = new ArrayList<>();
        for (BuildTool buildTool : BuildToolDetector.detect(Path.of(config.appPath()))) {
            if (name != null && !name.isBlank() && !buildTool.type().name().equalsIgnoreCase(name.trim())) {
                continue;
            }
            String result = buildTool.type() + ":" + Objects.requireNonNullElse(buildTool.version(), UNKNOWN_VERSION);
            results.add(new Result(query.fileType() + "-" + query.symbol(), getScannerType(), result));
        }
        logger.infof("Found %d build tool(s) in %s", results.size(), config.appPath());
        return results;
    }

    @Deprecated
    @Override
    public List<Result> executeQueries(Config config, Set<Query> queries) {
        return queries.stream().flatMap(q -> scansCodeFor(config, q).stream()).toList();
    }
}
