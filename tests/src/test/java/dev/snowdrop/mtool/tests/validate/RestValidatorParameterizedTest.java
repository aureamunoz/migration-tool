package dev.snowdrop.mtool.tests.validate;

import dev.snowdrop.mtool.model.validate.ValidationReport;
import dev.snowdrop.mtool.model.validate.ValidationResult;
import dev.snowdrop.mtool.model.validate.ValidationResult.Status;
import dev.snowdrop.mtool.model.validate.rest.RestEndpoint;
import dev.snowdrop.mtool.model.validate.rest.RestParameter;
import dev.snowdrop.mtool.model.validate.rest.RestParameter.Kind;
import dev.snowdrop.mtool.scanner.analyzer.JavaAnalyzer;
import dev.snowdrop.mtool.scanner.analyzer.JavaParserAnalyzer;
import dev.snowdrop.mtool.scanner.analyzer.TreeSitterAnalyzer;
import dev.snowdrop.mtool.validate.rest.RestEndpointExtractor;
import dev.snowdrop.mtool.validate.rest.RestValidator;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class RestValidatorParameterizedTest {

    @TempDir
    Path tempDir;

    static Stream<JavaAnalyzer> analyzers() {
        return Stream.of(new TreeSitterAnalyzer(), new JavaParserAnalyzer());
    }

    // --- Extraction ---

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void extractsSpringEndpoints(JavaAnalyzer analyzer) throws IOException {
        Path project = createProject(tempDir.resolve("spring"), SPRING_CONTROLLER);

        List<RestEndpoint> endpoints = new RestEndpointExtractor().extractEndpoints(analyzer.extractTypes(project));

        assertThat(endpoints).extracting(e -> e.httpMethod() + " " + e.path())
                .containsExactlyInAnyOrder(
                        "GET /api/todos",
                        "GET /api/todos/{id}",
                        "GET /api/todos/search",
                        "POST /api/todos",
                        "PUT /api/todos/{id}",
                        "DELETE /api/todos/{id}");

        RestEndpoint update = endpoint(endpoints, "PUT");
        assertThat(update.parameters()).containsExactly(new RestParameter(Kind.PATH, "id", "Long"));
        assertThat(update.requestBodyType()).isEqualTo("Todo");
        assertThat(update.returnType()).isEqualTo("ResponseEntity<Todo>");

        RestEndpoint list = endpoints.stream().filter(e -> "list".equals(e.methodName())).findFirst().orElseThrow();
        assertThat(list.parameters()).containsExactly(new RestParameter(Kind.QUERY, "completed", "Boolean"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void extractsJaxRsEndpoints(JavaAnalyzer analyzer) throws IOException {
        Path project = createProject(tempDir.resolve("quarkus"), QUARKUS_RESOURCE);

        List<RestEndpoint> endpoints = new RestEndpointExtractor().extractEndpoints(analyzer.extractTypes(project));

        assertThat(endpoints).extracting(e -> e.httpMethod() + " " + e.path())
                .containsExactlyInAnyOrder(
                        "GET /api/todos",
                        "GET /api/todos/{id}",
                        "GET /api/todos/search",
                        "POST /api/todos",
                        "PUT /api/todos/{id}",
                        "DELETE /api/todos/{id}");

        RestEndpoint update = endpoint(endpoints, "PUT");
        assertThat(update.parameters()).containsExactly(new RestParameter(Kind.PATH, "id", "Long"));
        assertThat(update.requestBodyType()).isEqualTo("Todo");
        assertThat(update.produces()).containsExactly("application/json");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void skipsRestClientInterfaces(JavaAnalyzer analyzer) throws IOException {
        Path project = createProject(tempDir.resolve("quarkus"), REST_CLIENT);

        List<RestEndpoint> endpoints = new RestEndpointExtractor().extractEndpoints(analyzer.extractTypes(project));

        assertThat(endpoints).isEmpty();
    }

    // --- Validation ---

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void migratedControllerHasNoFailures(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_CONTROLLER);
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_RESOURCE);

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.failed()).as(failures(report)).isZero();
        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.PASSED
                && r.evidence().contains("All 6 Spring endpoints found"));
        // ResponseEntity<Todo> -> raw Response cannot be checked from the signature
        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.WARNING
                && r.rule().name().equals("GET /api/todos/{id}")
                && r.evidence().contains("cannot compare response ResponseEntity<Todo> -> Response"));
        // List<Todo> on both sides, default JSON in Spring vs @Produces(JSON) in Quarkus
        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.PASSED
                && r.rule().name().equals("GET /api/todos/search"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void quarkusRestAnnotationsAreSupported(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_CONTROLLER);
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_REST_RESOURCE);

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.failed()).as(failures(report)).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void detectsMissingEndpoint(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_CONTROLLER);
        Path quarkus = createProject(tempDir.resolve("quarkus"),
                QUARKUS_RESOURCE.replace("@DELETE", "@POST"));

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.FAILED
                && r.rule().name().equals("All endpoints migrated")
                && r.evidence().contains("DELETE /api/todos/{id}"));
        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.WARNING
                && r.evidence().contains("Endpoints only in Quarkus: POST /api/todos/{id}"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void detectsParameterMismatch(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_CONTROLLER);
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_RESOURCE
                .replace("@QueryParam(\"keyword\") String keyword", "@QueryParam(\"q\") String keyword")
                .replace("@PathParam(\"id\") Long id) {\n        if", "@PathParam(\"id\") String id) {\n        if"));

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.FAILED
                && r.rule().name().equals("GET /api/todos/search")
                && r.evidence().contains("missing query param 'keyword'"));
        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.FAILED
                && r.rule().name().equals("DELETE /api/todos/{id}")
                && r.evidence().contains("path param 'id' type Long -> String"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void detectsMediaTypeAndBodyMismatch(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_EXPLICIT_MEDIA);
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_WRONG_MEDIA);

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.FAILED
                && r.rule().name().equals("POST /notes")
                && r.evidence().contains("consumes [application/xml] -> [application/json]")
                && r.evidence().contains("request body Note -> none"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void warnsOnPathConstants(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_CONSTANT_PATH);
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_NOTES);

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.WARNING
                && r.rule().name().equals("Spring unresolved paths")
                && r.evidence().contains("Paths.NOTES"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void requestMappingWithoutMethodMatchesAnyVerb(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_ANY_METHOD);
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_NOTES);

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.failed()).as(failures(report)).isZero();
        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.WARNING
                && r.evidence().contains("Spring accepts every HTTP method, Quarkus only GET"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void extractsMvcViewEndpoints(JavaAnalyzer analyzer) throws IOException {
        Path project = createProject(tempDir.resolve("spring"), SPRING_MVC_CONTROLLER);

        List<RestEndpoint> endpoints = new RestEndpointExtractor().extractEndpoints(analyzer.extractTypes(project));

        RestEndpoint edit = endpoints.stream()
                .filter(e -> "initUpdateForm".equals(e.methodName())).findFirst().orElseThrow();
        assertThat(edit.view()).isTrue();
        // {ownerId} is read by the @ModelAttribute method, not declared by the handler
        assertThat(edit.parameters()).containsExactly(new RestParameter(Kind.PATH, "ownerId", null));

        RestEndpoint find = endpoints.stream()
                .filter(e -> "processFindForm".equals(e.methodName())).findFirst().orElseThrow();
        assertThat(find.openParameters()).isTrue();
        assertThat(find.parameters()).containsExactly(new RestParameter(Kind.QUERY, "page", "int"));

        RestEndpoint api = endpoints.stream()
                .filter(e -> "ownersJson".equals(e.methodName())).findFirst().orElseThrow();
        assertThat(api.view()).isFalse();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void migratedMvcControllerHasNoFailures(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_MVC_CONTROLLER);
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_QUTE_RESOURCE, QUARKUS_OWNERS_API);

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.failed()).as(failures(report)).isZero();
        // String view name -> TemplateInstance, default text/html -> @Produces(TEXT_HTML)
        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.PASSED
                && r.rule().name().equals("GET /owners/{ownerId}/edit")
                && r.evidence().contains("renders a view"));
        // Owner model attribute -> @QueryParam("lastName"): not reported as an extra param.
        // A WARNING because the Quarkus method returns a raw Response.
        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.WARNING
                && r.rule().name().equals("GET /owners")
                && r.evidence().contains("bound to an object are not compared"));
        // view name (maybe a redirect) -> raw Response
        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.WARNING
                && r.rule().name().equals("POST /owners/{ownerId}/edit")
                && r.evidence().contains("cannot compare response view (String) -> Response"));
        assertThat(report.getResults()).noneMatch(r -> r.evidence().contains("extra"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void viewMigratedToJsonBodyFails(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_MVC_CONTROLLER);
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_QUTE_RESOURCE
                .replace("public TemplateInstance initUpdateForm(", "public Owner initUpdateForm("),
                QUARKUS_OWNERS_API);

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.FAILED
                && r.rule().name().equals("GET /owners/{ownerId}/edit")
                && r.evidence().contains("response view (String) -> Owner"));
    }

    // --- Inheritance, constants and base paths ---

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void extractsEndpointsFromInterfaces(JavaAnalyzer analyzer) throws IOException {
        Path project = createProject(tempDir.resolve("spring"), SPRING_OWNERS_API, SPRING_OWNER_CONTROLLER);

        List<RestEndpoint> endpoints = new RestEndpointExtractor().extractEndpoints(analyzer.extractTypes(project));

        // the interface gives no endpoint by itself: they belong to the class that implements it
        assertThat(endpoints).extracting(e -> e.httpMethod() + " " + e.path() + " " + e.className())
                .containsExactlyInAnyOrder(
                        "GET /api/owners OwnerRestController",
                        "GET /api/owners/{ownerId} OwnerRestController");
        assertThat(endpoints).allMatch(RestEndpoint::pathResolved);
        RestEndpoint get = endpoints.stream()
                .filter(e -> "getOwner".equals(e.methodName())).findFirst().orElseThrow();
        assertThat(get.parameters()).containsExactly(new RestParameter(Kind.PATH, "ownerId", "Integer"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void migratedInterfacesHaveNoFailures(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_OWNER_CONTROLLER);
        // openapi-generator writes the interface to target/generated-sources
        createSources(spring.resolve("target/generated-sources/openapi/src/main/java/com/example"), SPRING_OWNERS_API);
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_OWNERS_JAXRS_API, QUARKUS_OWNER_RESOURCE);
        writeProperties(quarkus, "quarkus.rest.path=/api");

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.failed()).as(failures(report)).isZero();
        assertThat(report.warnings()).as(report.getResults().toString()).isZero();
        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.PASSED
                && r.evidence().contains("All 2 Spring endpoints found"));
        // ResponseEntity<List<@Valid OwnerDto>> -> RestResponse<List<OwnerDto>>
        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.PASSED
                && r.rule().name().equals("GET /api/owners"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void warnsWhenGeneratedSourcesAreMissing(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_OWNER_CONTROLLER);
        Files.writeString(spring.resolve("pom.xml"),
                "<project><build><plugins><plugin><artifactId>openapi-generator-maven-plugin</artifactId>"
                        + "</plugin></plugins></build></project>");
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_OWNERS_JAXRS_API, QUARKUS_OWNER_RESOURCE);

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.WARNING
                && r.rule().name().equals("Spring sources complete")
                && r.evidence().contains("run 'mvn generate-sources'")
                && r.evidence().contains("OwnerRestController implements OwnersApi"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void resolvesPathConstants(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_CONSTANT_PATH, PATHS_CONSTANTS);
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_NOTES);

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.failed()).as(failures(report)).isZero();
        assertThat(report.getResults()).noneMatch(r -> r.rule().name().endsWith("unresolved paths"));
        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.PASSED
                && r.rule().name().equals("GET /notes"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void missingEndpointIsWarningWhenRoutesAreRegisteredInCode(JavaAnalyzer analyzer) throws IOException {
        // POST /notes has no Quarkus endpoint on its path: it may be one of the routes registered in code
        Path spring = createProject(tempDir.resolve("spring"), SPRING_CONTROLLER, SPRING_EXPLICIT_MEDIA);
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_RESOURCE, QUARKUS_ROUTES);

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.WARNING
                && r.rule().name().equals("All endpoints migrated")
                && r.evidence().contains("POST /notes")
                && r.evidence().contains("Check the routes registered in code by Routes"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void changedVerbFailsEvenWithRoutesInCode(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_CONTROLLER);
        Path quarkus = createProject(tempDir.resolve("quarkus"),
                QUARKUS_RESOURCE.replace("@DELETE", "@POST"), QUARKUS_ROUTES);

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.FAILED
                && r.rule().name().equals("All endpoints migrated")
                && r.evidence().contains("DELETE /api/todos/{id}")
                && r.evidence().contains("Quarkus has"));
    }

    // --- Parameters that are not request params ---

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void ignoresParamsThatAreNotRequestParams(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_ME_CONTROLLER);
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_ME_RESOURCE);

        List<RestEndpoint> endpoints = new RestEndpointExtractor().extractEndpoints(analyzer.extractTypes(spring));
        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        // session and request attributes, the principal, @Value, matrix variables and multipart parts
        assertThat(endpoints).allSatisfy(e -> {
            assertThat(e.parameters()).isEmpty();
            assertThat(e.openParameters()).isFalse();
        });
        assertThat(report.failed()).as(failures(report)).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void ignoresTestSources(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_CONTROLLER);
        // a controller stub used by the tests is not an endpoint of the application
        createSources(spring.resolve("src/test/java/com/example"), SPRING_TEST_STUB);
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_RESOURCE);

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.failed()).as(failures(report)).isZero();
        assertThat(report.getResults()).noneMatch(r -> r.evidence().contains("/stub"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void readsBasePathFromYaml(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_OWNER_CONTROLLER);
        createSources(spring.resolve("target/generated-sources/openapi/src/main/java/com/example"), SPRING_OWNERS_API);
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_OWNERS_JAXRS_API, QUARKUS_OWNER_RESOURCE);
        Path resources = quarkus.resolve("src/main/resources");
        Files.createDirectories(resources);
        Files.writeString(resources.resolve("application.yml"), """
                quarkus:
                  rest:
                    path: /api
                """);

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        assertThat(report.failed()).as(failures(report)).isZero();
        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.PASSED
                && r.rule().name().equals("GET /api/owners"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void requestParamMapBindsEveryParam(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_PARAM_MAPS);

        List<RestEndpoint> endpoints = new RestEndpointExtractor().extractEndpoints(analyzer.extractTypes(spring));

        // a map without a name binds every query param: there is no param to compare by name
        assertThat(endpoints).hasSize(2).allSatisfy(e -> assertThat(e.parameters()).isEmpty());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("analyzers")
    void optionalParamMatchesItsType(JavaAnalyzer analyzer) throws IOException {
        Path spring = createProject(tempDir.resolve("spring"), SPRING_OPTIONAL_PARAM);
        Path quarkus = createProject(tempDir.resolve("quarkus"), QUARKUS_ITEMS);

        ValidationReport report = new RestValidator(analyzer, spring).validate(quarkus);

        // @RequestParam Optional<Integer> page -> @QueryParam("page") Integer page
        assertThat(report.failed()).as(failures(report)).isZero();
        assertThat(report.getResults()).anyMatch(r -> r.status() == Status.PASSED
                && r.rule().name().equals("GET /items"));
    }

    // --- Helpers ---

    private static RestEndpoint endpoint(List<RestEndpoint> endpoints, String httpMethod) {
        return endpoints.stream().filter(e -> httpMethod.equals(e.httpMethod())).findFirst().orElseThrow();
    }

    private static String failures(ValidationReport report) {
        return report.getResults().stream()
                .filter(r -> r.status() == Status.FAILED)
                .map(r -> r.rule().name() + ": " + r.evidence())
                .toList().toString();
    }

    private Path createProject(Path root, String... sources) throws IOException {
        createSources(root.resolve("src/main/java/com/example"), sources);
        return root;
    }

    private static void createSources(Path srcDir, String... sources) throws IOException {
        Files.createDirectories(srcDir);
        for (String source : sources) {
            Matcher m = Pattern.compile("(?:class|interface)\\s+(\\w+)").matcher(source);
            String className = m.find() ? m.group(1) : "Unknown";
            Files.writeString(srcDir.resolve(className + ".java"), source);
        }
    }

    private static void writeProperties(Path project, String content) throws IOException {
        Path resources = project.resolve("src/main/resources");
        Files.createDirectories(resources);
        Files.writeString(resources.resolve("application.properties"), content);
    }

    // @formatter:off
    private static final String SPRING_CONTROLLER = """
            package com.example;

            import jakarta.validation.Valid;
            import org.springframework.http.HttpStatus;
            import org.springframework.http.ResponseEntity;
            import org.springframework.web.bind.annotation.*;

            import java.util.List;

            @RestController
            @RequestMapping("/api/todos")
            public class TodoController {

                @GetMapping
                public List<Todo> list(@RequestParam(required = false) Boolean completed) {
                    return null;
                }

                @GetMapping("/{id}")
                public ResponseEntity<Todo> get(@PathVariable Long id) {
                    return null;
                }

                @GetMapping("/search")
                public List<Todo> search(@RequestParam String keyword) {
                    return null;
                }

                @PostMapping
                public ResponseEntity<Todo> create(@Valid @RequestBody Todo todo) {
                    return null;
                }

                @PutMapping("/{id}")
                public ResponseEntity<Todo> update(@PathVariable Long id, @Valid @RequestBody Todo todo) {
                    return null;
                }

                @DeleteMapping("/{id}")
                public ResponseEntity<Void> delete(@PathVariable Long id) {
                    return null;
                }
            }
            """;

    private static final String QUARKUS_RESOURCE = """
            package com.example;

            import jakarta.inject.Inject;
            import jakarta.validation.Valid;
            import jakarta.ws.rs.*;
            import jakarta.ws.rs.core.MediaType;
            import jakarta.ws.rs.core.Response;

            import java.util.List;

            @Path("/api/todos")
            @Produces(MediaType.APPLICATION_JSON)
            @Consumes(MediaType.APPLICATION_JSON)
            public class TodoResource {

                @Inject
                TodoService todoService;

                @GET
                public List<Todo> list(@QueryParam("completed") Boolean completed) {
                    return null;
                }

                @GET
                @Path("/{id}")
                public Response get(@PathParam("id") Long id) {
                    return null;
                }

                @GET
                @Path("/search")
                public List<Todo> search(@QueryParam("keyword") String keyword) {
                    return null;
                }

                @POST
                public Response create(@Valid Todo todo) {
                    return null;
                }

                @PUT
                @Path("/{id}")
                public Response update(@PathParam("id") Long id, @Valid Todo todo) {
                    return null;
                }

                @DELETE
                @Path("/{id}")
                public Response delete(@PathParam("id") Long id) {
                    if (id == null) {
                        return null;
                    }
                    return null;
                }
            }
            """;

    private static final String QUARKUS_REST_RESOURCE = """
            package com.example;

            import jakarta.ws.rs.*;
            import org.jboss.resteasy.reactive.RestPath;
            import org.jboss.resteasy.reactive.RestQuery;
            import org.jboss.resteasy.reactive.RestResponse;
            import io.smallrye.mutiny.Uni;

            import java.util.List;

            @Path("/api/todos/")
            public class TodoResource {

                @GET
                public Uni<List<Todo>> list(@RestQuery Boolean completed) {
                    return null;
                }

                @GET
                @Path("{id:\\\\d+}")
                public RestResponse<Todo> get(@RestPath Long id) {
                    return null;
                }

                @GET
                @Path("search")
                public List<Todo> search(@RestQuery String keyword) {
                    return null;
                }

                @POST
                public RestResponse<Todo> create(Todo todo) {
                    return null;
                }

                @PUT
                @Path("{id}")
                public Uni<Todo> update(@RestPath long id, Todo todo) {
                    return null;
                }

                @DELETE
                @Path("{id}")
                public void delete(@RestPath Long id) {
                }
            }
            """;

    /** As openapi-generator writes it with the spring generator and interfaceOnly. */
    private static final String SPRING_OWNERS_API = """
            package com.example;

            import jakarta.validation.Valid;
            import java.util.List;
            import org.springframework.http.ResponseEntity;
            import org.springframework.web.bind.annotation.*;

            public interface OwnersApi {

                String PATH_LIST_OWNERS = "/owners";

                @RequestMapping(
                    method = RequestMethod.GET,
                    value = OwnersApi.PATH_LIST_OWNERS,
                    produces = { "application/json" }
                )
                default ResponseEntity<List<@Valid OwnerDto>> listOwners() {
                    return null;
                }

                String PATH_GET_OWNER = PATH_LIST_OWNERS + "/{ownerId}";

                @RequestMapping(
                    method = RequestMethod.GET,
                    value = OwnersApi.PATH_GET_OWNER,
                    produces = { "application/json" }
                )
                default ResponseEntity<OwnerDto> getOwner(@PathVariable("ownerId") Integer ownerId) {
                    return null;
                }
            }
            """;

    private static final String SPRING_OWNER_CONTROLLER = """
            package com.example;

            import java.util.List;
            import org.springframework.http.ResponseEntity;
            import org.springframework.web.bind.annotation.*;

            @RestController
            @RequestMapping("/api")
            public class OwnerRestController implements OwnersApi {

                @Override
                public ResponseEntity<OwnerDto> getOwner(Integer ownerId) {
                    return null;
                }
            }
            """;

    /** As openapi-generator writes it with the jaxrs-spec generator and interfaceOnly. */
    private static final String QUARKUS_OWNERS_JAXRS_API = """
            package com.example;

            import jakarta.ws.rs.*;
            import java.util.List;
            import org.jboss.resteasy.reactive.RestResponse;

            @Path("/owners")
            public interface OwnersApi {

                @GET
                @Produces({ "application/json" })
                RestResponse<List<OwnerDto>> listOwners();

                @GET
                @Path("/{ownerId}")
                @Produces({ "application/json" })
                RestResponse<OwnerDto> getOwner(@PathParam("ownerId") Integer ownerId);
            }
            """;

    private static final String QUARKUS_OWNER_RESOURCE = """
            package com.example;

            import jakarta.enterprise.context.ApplicationScoped;
            import java.util.List;
            import org.jboss.resteasy.reactive.RestResponse;

            @ApplicationScoped
            public class OwnerResource implements OwnersApi {

                @Override
                public RestResponse<List<OwnerDto>> listOwners() {
                    return null;
                }

                @Override
                public RestResponse<OwnerDto> getOwner(Integer ownerId) {
                    return null;
                }
            }
            """;

    private static final String PATHS_CONSTANTS = """
            package com.example;

            public final class Paths {

                public static final String ROOT = "/";
                public static final String NOTES = ROOT + "notes";
            }
            """;

    private static final String QUARKUS_ROUTES = """
            package com.example;

            import io.vertx.ext.web.Router;
            import jakarta.enterprise.context.ApplicationScoped;
            import jakarta.enterprise.event.Observes;

            @ApplicationScoped
            public class Routes {

                void init(@Observes Router router) {
                    router.delete("/api/todos/:id").handler(ctx -> ctx.end());
                }
            }
            """;

    private static final String SPRING_ME_CONTROLLER = """
            package com.example;

            import org.springframework.beans.factory.annotation.Value;
            import org.springframework.security.core.annotation.AuthenticationPrincipal;
            import org.springframework.web.bind.annotation.*;
            import org.springframework.web.multipart.MultipartFile;

            @RestController
            public class MeController {

                @GetMapping("/me")
                public String me(@SessionAttribute("user") String user, @RequestAttribute("rid") String rid,
                        @AuthenticationPrincipal String principal, @Value("${app.name}") String appName,
                        @MatrixVariable("q") String q) {
                    return user;
                }

                @PostMapping("/me/avatar")
                public String avatar(@RequestPart("file") MultipartFile file) {
                    return "";
                }
            }
            """;

    private static final String QUARKUS_ME_RESOURCE = """
            package com.example;

            import jakarta.ws.rs.*;

            @Path("/me")
            public class MeResource {

                @GET
                public String me() {
                    return "";
                }

                @POST
                @Path("/avatar")
                public String avatar() {
                    return "";
                }
            }
            """;

    private static final String SPRING_TEST_STUB = """
            package com.example;

            import org.springframework.web.bind.annotation.*;

            @RestController
            public class StubController {

                @GetMapping("/stub")
                public String stub() {
                    return "";
                }
            }
            """;

    private static final String SPRING_PARAM_MAPS = """
            package com.example;

            import org.springframework.util.MultiValueMap;
            import org.springframework.web.bind.annotation.*;

            @RestController
            public class SearchController {

                @GetMapping("/search")
                public String search(@RequestParam MultiValueMap<String, String> all) {
                    return "";
                }

                @GetMapping("/find")
                public String find(@RequestParam java.util.Map<String, String> all) {
                    return "";
                }
            }
            """;

    private static final String SPRING_OPTIONAL_PARAM = """
            package com.example;

            import java.util.List;
            import java.util.Optional;
            import org.springframework.web.bind.annotation.*;

            @RestController
            public class ItemController {

                @GetMapping("/items")
                public List<String> items(@RequestParam Optional<Integer> page) {
                    return List.of();
                }
            }
            """;

    private static final String QUARKUS_ITEMS = """
            package com.example;

            import jakarta.ws.rs.*;
            import java.util.List;

            @Path("/items")
            public class ItemResource {

                @GET
                public List<String> items(@QueryParam("page") Integer page) {
                    return List.of();
                }
            }
            """;

    private static final String REST_CLIENT = """
            package com.example;

            import jakarta.ws.rs.*;
            import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

            @Path("/remote")
            @RegisterRestClient
            public interface RemoteClient {

                @GET
                String hello();
            }
            """;

    private static final String SPRING_EXPLICIT_MEDIA = """
            package com.example;

            import org.springframework.http.MediaType;
            import org.springframework.web.bind.annotation.*;

            @RestController
            public class NoteController {

                @PostMapping(path = "/notes", consumes = MediaType.APPLICATION_XML_VALUE)
                public Note create(@RequestBody Note note) {
                    return note;
                }
            }
            """;

    private static final String QUARKUS_WRONG_MEDIA = """
            package com.example;

            import jakarta.ws.rs.*;
            import jakarta.ws.rs.core.MediaType;

            @Path("notes")
            public class NoteResource {

                @POST
                @Consumes({MediaType.APPLICATION_JSON})
                public Note create(@HeaderParam("X-Trace") String trace) {
                    return null;
                }
            }
            """;

    private static final String SPRING_CONSTANT_PATH = """
            package com.example;

            import org.springframework.web.bind.annotation.*;

            @RestController
            @RequestMapping(Paths.NOTES)
            public class NoteController {

                @GetMapping
                public String all() {
                    return "";
                }
            }
            """;

    private static final String SPRING_ANY_METHOD = """
            package com.example;

            import org.springframework.web.bind.annotation.*;

            @RestController
            public class NoteController {

                @RequestMapping("/notes")
                public String all() {
                    return "";
                }
            }
            """;

    private static final String QUARKUS_NOTES = """
            package com.example;

            import jakarta.ws.rs.*;

            @Path("/notes")
            public class NoteResource {

                @GET
                public String all() {
                    return "";
                }
            }
            """;
    private static final String SPRING_MVC_CONTROLLER = """
            package com.example;

            import jakarta.validation.Valid;
            import org.springframework.stereotype.Controller;
            import org.springframework.ui.Model;
            import org.springframework.validation.BindingResult;
            import org.springframework.web.bind.annotation.*;
            import org.springframework.web.servlet.mvc.support.RedirectAttributes;

            import java.util.List;

            @Controller
            class OwnerController {

                @ModelAttribute("owner")
                public Owner findOwner(@PathVariable(name = "ownerId", required = false) Integer ownerId) {
                    return null;
                }

                @GetMapping("/owners")
                public String processFindForm(@RequestParam(defaultValue = "1") int page, Owner owner,
                        BindingResult result, Model model) {
                    return "owners/ownersList";
                }

                @GetMapping("/owners/{ownerId}/edit")
                public String initUpdateForm() {
                    return "owners/createOrUpdateOwnerForm";
                }

                @PostMapping("/owners/{ownerId}/edit")
                public String processUpdateForm(@Valid Owner owner, BindingResult result,
                        @PathVariable("ownerId") int ownerId, RedirectAttributes redirectAttributes) {
                    return "redirect:/owners/{ownerId}";
                }

                @GetMapping("/api/owners")
                @ResponseBody
                public List<Owner> ownersJson() {
                    return null;
                }
            }
            """;

    private static final String QUARKUS_QUTE_RESOURCE = """
            package com.example;

            import io.quarkus.qute.TemplateInstance;
            import jakarta.ws.rs.*;
            import jakarta.ws.rs.core.MediaType;
            import jakarta.ws.rs.core.Response;

            import java.util.List;

            @Path("/owners")
            @Produces(MediaType.TEXT_HTML)
            class OwnerController {

                @GET
                public Response processFindForm(@QueryParam("page") @DefaultValue("1") int page,
                        @QueryParam("lastName") String lastName) {
                    return null;
                }

                @GET
                @Path("/{ownerId}/edit")
                public TemplateInstance initUpdateForm(@PathParam("ownerId") int ownerId) {
                    return null;
                }

                @POST
                @Path("/{ownerId}/edit")
                @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
                public Response processUpdateForm(@BeanParam OwnerForm form, @PathParam("ownerId") int ownerId) {
                    return null;
                }
            }
            """;

    private static final String QUARKUS_OWNERS_API = """
            package com.example;

            import jakarta.ws.rs.*;
            import jakarta.ws.rs.core.MediaType;

            import java.util.List;

            @Path("/api/owners")
            @Produces(MediaType.APPLICATION_JSON)
            public class OwnersApi {

                @GET
                public List<Owner> ownersJson() {
                    return null;
                }
            }
            """;
    // @formatter:on
}
