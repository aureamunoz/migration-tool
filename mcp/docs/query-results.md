# Results of the queries and `mapTo`

This page lists, for each query, the scanner that runs it and the match it returns.
Use it to write the `from: result.<field>` of a `mapTo` (see [Values of `migration-spec.yaml`](../README.md#values-of-migration-specyaml-mapto)).

Each match of the JSON report has a `type`, e.g. `"type": "framework"`.
The `type` tells which fields the match has.
A field that the scanner cannot give is left out of the JSON: a `mapTo` on it gives no value and a warning.

## Queries

| Query | Scanner | Match `type` |
|---|---|---|
| `application.buildtool` | application | [`build-tool`](#build-tool) |
| `application.framework`, `application.framework.version` | application | [`framework`](#framework) |
| `application.java.version` | application | [`java-version`](#java-version) |
| `pom.framework`, `pom.framework.version` | maven | [`framework`](#framework) |
| `pom.java.version` | maven | [`java-version`](#java-version) |
| `pom.dependency` | maven, treesitter | [`dependency`](#dependency) |
| `java.annotation` | treesitter, openrewrite | [`annotation`](#annotation) |
| `java.class`, `java.interface` | treesitter | [`java-type`](#java-type) |
| `java.class` | openrewrite | [`java-type`](#java-type) |
| `java.import` | treesitter | [`file-content`](#file-content) |
| `properties.key` | file-search, openrewrite | [`file-content`](#file-content) |
| `find all properties`, `find all html` | treesitter | [`file-content`](#file-content) |
| `source.file` | openrewrite | [`recipe`](#recipe) |

The `application` queries work for Maven and Gradle.
Prefer them to the `pom` queries.

## Matches

The examples come from `applications/spring-boot-todo-app`.

### `build-tool`

| Field | Example | Note |
|---|---|---|
| `name` | `Maven` | `Maven` or `Gradle` |
| `version` | `3.9.4` | From the wrapper. `unknown` without a wrapper |

```yaml
- id: build-tool
  query: find application.buildtool
  scanner: application
  mapTo:
    - from: result.name
      to: source_technology.build_tool
```

### `framework`

| Field | Example | Note |
|---|---|---|
| `name` | `spring-boot` | `spring-boot`, `spring` or `quarkus` |
| `version` | `3.5.3` | Only with the `.version` queries. `unknown` when not found |
| `location` | `pom.xml` | See [Location](#location) |
| `description` | `parent org.springframework.boot:spring-boot-starter-parent:3.5.3` | How the framework is declared |

A Spring Boot application has two matches: `spring-boot` and `spring`.
Filter the query to keep one, otherwise `result.version` gives a warning:

```yaml
- id: spring-boot-version
  query: find application.framework.version is 'spring-boot'
  scanner: application
  mapTo:
    - from: result.version
      to: source_technology.spring_boot_version
```

### `java-version`

| Field | Example | Note |
|---|---|---|
| `version` | `21` | `1.8` is given as `8`. `unknown` when not declared |
| `location` | `pom.xml` | See [Location](#location) |
| `description` | `property maven.compiler.release=${java.version} → java.version=21` | How the version is declared, or why it is unknown |

```yaml
- id: java-version
  query: find application.java.version
  scanner: application
  mapTo:
    - from: result.version
      to: source_technology.java_version
```

### `dependency`

| Field | Example | Note |
|---|---|---|
| `groupId` | `org.springframework.boot` | |
| `artifactId` | `spring-boot-starter-web` | |
| `version` | `3.5.3` | Only with the maven scanner. `unknown` when it cannot be resolved |
| `location` | `pom.xml` | See [Location](#location) |

```yaml
- id: spring-web-starter
  query: find pom.dependency is (gavs='org.springframework.boot:spring-boot-starter-web')
  scanner: maven
  mapTo:
    - from: exists
      to: detected_features.spring_web
```

### `annotation`

| Field | Example | Note |
|---|---|---|
| `name` | `Table` | The simple name |
| `fqn` | `jakarta.persistence.Table` | Left out when the scanner cannot resolve it |
| `arguments.<name>` | `"tasks"` | The value as written in the source, quotes included. The single value of `@Path("/tasks")` is `arguments.value` |
| `location` | `src/main/java/com/todo/app/entity/Task.java`, line 9 | See [Location](#location). No position with openrewrite |

```yaml
- id: entities
  query: find java.annotation is 'jakarta.persistence.Entity'
  mapTo:
    - from: exists
      to: detected_features.spring_data_jpa
```

### `java-type`

| Field | Example | Note |
|---|---|---|
| `name` | `com.todo.app.entity.Task` | The FQN of the type |
| `kind` | `CLASS` | `CLASS`, `INTERFACE`, `ENUM`, `RECORD` or `ANNOTATION_TYPE`. Left out with openrewrite |
| `superclass` | | The FQN when the scanner resolves it, otherwise the name as written. Left out when the type has none |
| `interfaces` | | A list: see [Lists and objects](#lists-and-objects) |
| `location` | `src/main/java/com/todo/app/entity/Task.java` | See [Location](#location). No position with openrewrite |

```yaml
- id: security-config
  query: find java.class is 'SecurityConfig'
  mapTo:
    - from: exists
      to: detected_features.spring_security
```

### `file-content`

A text found in a file.
All the data is in `location`:

| Query | `location.text` |
|---|---|
| `java.import` | The imported name, e.g. `org.springframework.data.jpa.repository.JpaRepository` |
| `properties.key` | The key, e.g. `spring.datasource.url` |
| `find all properties`, `find all html` | The source of the node |

```yaml
- id: spring-kafka
  query: find java.import is 'org.springframework.kafka.*'
  mapTo:
    - from: exists
      to: detected_features.spring_kafka
```

### `recipe`

A match of an OpenRewrite recipe.

| Field | Note |
|---|---|
| `recipe` | The recipe that found the match |
| `description` | Left out when the recipe gives none |
| `location` | The file and the text found. No position |

### Location

Most matches have a `location`:

| Field | Example | Note |
|---|---|---|
| `location.file` | `src/main/java/com/todo/app/entity/Task.java` | Relative to the application |
| `location.start.line` | `9` | Left out when the scanner only knows the file |
| `location.start.column` | `1` | Left out when the scanner does not know it |
| `location.end.line`, `location.end.column` | | The end, exclusive |
| `location.text` | `spring.datasource.url` | The text of the match |
| `location.lineContent` | `spring.datasource.url=jdbc:mysql://127.0.0.1:3306/todo` | The whole line, trimmed |

## Lists and objects

Use a field with a single value: a string, a number or a boolean.
A list (e.g. `interfaces`) or an object (e.g. `location`) is written as JSON text, e.g. `"[]"`.

## Several matches

`exists`, `count` and `complexity` use all the matches.
`result.<field>` needs the same value in all the matches.
With different values, the field has no value and the report has a warning:

```
prop: 4 matches with different values for result.location.text: [spring.datasource.url, spring.datasource.username, ...]. Filter the query to keep one match
```
