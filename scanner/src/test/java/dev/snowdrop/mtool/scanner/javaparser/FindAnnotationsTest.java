package dev.snowdrop.mtool.scanner.javaparser;

import dev.snowdrop.mtool.scanner.javaparser.search.FindAnnotations;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FindAnnotationsTest {

    @Test
    void findMarkerAnnotation() {
        String source = """
                public class HomeCinema {
                    @Deprecated
                    public void display() {
                        System.out.println("Deprecated display()");
                    }
                }
                """;

        List<FindAnnotations.AnnotationMatch> matches = FindAnnotations.find(source, "@java.lang.Deprecated");

        assertThat(matches).hasSize(1);
        assertThat(matches.getFirst().annotationName()).isEqualTo("Deprecated");
        assertThat(matches.getFirst().enclosingClass()).isEqualTo("HomeCinema");
        assertThat(matches.getFirst().line()).isEqualTo(2);
    }

    @Test
    void findAndMarkAnnotation() {
        String source = """
                public class HomeCinema {
                    @Deprecated
                    public void display() {
                        System.out.println("Deprecated display()");
                    }
                }
                """;

        String marked = FindAnnotations.findAndMark(source, "@java.lang.Deprecated");

        assertThat(marked).isEqualTo("""
                public class HomeCinema {
                    /*~~>*/@Deprecated
                    public void display() {
                        System.out.println("Deprecated display()");
                    }
                }
                """);
    }

    @Test
    void findAnnotationBySimpleName() {
        String source = """
                public class OrderService {
                    @Override
                    public String toString() {
                        return "OrderService";
                    }
                }
                """;

        List<FindAnnotations.AnnotationMatch> matches = FindAnnotations.find(source, "Override");

        assertThat(matches).hasSize(1);
        assertThat(matches.getFirst().enclosingClass()).isEqualTo("OrderService");
    }

    @Test
    void findMultipleAnnotations() {
        String source = """
                public class Controller {
                    @Deprecated
                    @Override
                    public String handle() {
                        return "";
                    }
                    @Deprecated
                    public void legacy() {}
                }
                """;

        List<FindAnnotations.AnnotationMatch> matches = FindAnnotations.find(source, "Deprecated");

        assertThat(matches).hasSize(2);
        assertThat(matches).allSatisfy(m -> assertThat(m.enclosingClass()).isEqualTo("Controller"));
    }

    @Test
    void findAndMarkMultipleAnnotations() {
        String source = """
                public class Controller {
                    @Deprecated
                    @Override
                    public String handle() {
                        return "";
                    }
                    @Deprecated
                    public void legacy() {}
                }
                """;

        String marked = FindAnnotations.findAndMark(source, "Deprecated");

        assertThat(marked).isEqualTo("""
                public class Controller {
                    /*~~>*/@Deprecated
                    @Override
                    public String handle() {
                        return "";
                    }
                    /*~~>*/@Deprecated
                    public void legacy() {}
                }
                """);
    }

    @Test
    void findSingleMemberAnnotation() {
        String source = """
                public class Calc {
                    @SuppressWarnings("unchecked")
                    public void compute() {}
                }
                """;

        List<FindAnnotations.AnnotationMatch> matches = FindAnnotations.find(source, "@java.lang.SuppressWarnings");

        assertThat(matches).hasSize(1);
        assertThat(matches.getFirst().annotationName()).isEqualTo("SuppressWarnings");
    }

    @Test
    void findNormalAnnotation() {
        String source = """
                import java.lang.annotation.*;

                public class Config {
                    @Retention(RetentionPolicy.RUNTIME)
                    @Target(ElementType.METHOD)
                    public @interface MyAnnotation {
                        String value();
                        int count();
                    }
                }
                """;

        List<FindAnnotations.AnnotationMatch> matches = FindAnnotations.find(source, "Retention");

        assertThat(matches).hasSize(1);
    }

    @Test
    void noMatchReturnsEmptyList() {
        String source = """
                public class Plain {
                    public void doSomething() {}
                }
                """;

        List<FindAnnotations.AnnotationMatch> matches = FindAnnotations.find(source, "Deprecated");

        assertThat(matches).isEmpty();
    }

    @Test
    void findAndMarkNoMatchReturnsOriginal() {
        String source = """
                public class Plain {
                    public void doSomething() {}
                }
                """;

        String marked = FindAnnotations.findAndMark(source, "Deprecated");

        assertThat(marked).isEqualTo(source);
    }

    @Test
    void findClassLevelAnnotation() {
        String source = """
                @Deprecated
                public class LegacyService {
                    public void run() {}
                }
                """;

        List<FindAnnotations.AnnotationMatch> matches = FindAnnotations.find(source, "Deprecated");

        assertThat(matches).hasSize(1);
        assertThat(matches.getFirst().enclosingClass()).isEqualTo("LegacyService");
    }

    @Test
    void findSpringTransactionalDoesNotMatchTheJakartaOne() {
        String source = """
                import jakarta.transaction.Transactional;

                public class OrderService {
                    @Transactional
                    public void save() {}
                }
                """;

        assertThat(FindAnnotations.find(source, "@org.springframework.transaction.annotation.Transactional")).isEmpty();
        assertThat(FindAnnotations.find(source, "@jakarta.transaction.Transactional")).hasSize(1);
    }

    @Test
    void findTransactionalByImportAndByFullyQualifiedName() {
        String source = """
                import org.springframework.transaction.annotation.Transactional;

                public class OrderService {
                    @Transactional
                    public void save() {}

                    @jakarta.transaction.Transactional
                    public void update() {}
                }
                """;

        List<FindAnnotations.AnnotationMatch> spring = FindAnnotations.find(source,
                "@org.springframework.transaction.annotation.Transactional");
        List<FindAnnotations.AnnotationMatch> jakarta = FindAnnotations.find(source, "@jakarta.transaction.Transactional");

        assertThat(spring).hasSize(1);
        assertThat(spring.getFirst().line()).isEqualTo(4);
        assertThat(jakarta).hasSize(1);
        assertThat(jakarta.getFirst().line()).isEqualTo(7);
        // A simple name matches whatever the package
        assertThat(FindAnnotations.find(source, "Transactional")).hasSize(2);
    }

    @Test
    void findAnnotationOfAWildcardImport() {
        String source = """
                import org.springframework.transaction.annotation.*;

                public class OrderService {
                    @Transactional
                    public void save() {}
                }
                """;

        assertThat(FindAnnotations.find(source, "@org.springframework.transaction.annotation.Transactional")).hasSize(1);
        assertThat(FindAnnotations.find(source, "@jakarta.transaction.Transactional")).isEmpty();
    }

    @Test
    void findAnnotationOfTheSamePackage() {
        String source = """
                package org.springframework.transaction.annotation;

                public class OrderService {
                    @Transactional
                    public void save() {}
                }
                """;

        assertThat(FindAnnotations.find(source, "@org.springframework.transaction.annotation.Transactional")).hasSize(1);
        assertThat(FindAnnotations.find(source, "@jakarta.transaction.Transactional")).isEmpty();
    }

    @Test
    void findAnnotationInASourceWithRecordsAndSealedClasses() {
        String source = """
                public sealed interface Shape permits Circle {
                }

                @Deprecated
                record Circle(double radius) implements Shape {
                }

                class ShapeService {
                    Object describe(Shape shape) {
                        return switch (shape) {
                            case Circle c -> c.radius();
                        };
                    }
                }
                """;

        List<FindAnnotations.AnnotationMatch> matches = FindAnnotations.find(source, "@java.lang.Deprecated");

        assertThat(matches).hasSize(1);
    }
}