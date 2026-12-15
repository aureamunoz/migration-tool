package dev.snowdrop.mtool.model.java;

import dev.snowdrop.mtool.model.analyze.AnnotationInfo;

import java.util.List;

public record JavaParameter(String name, String typeName, List<AnnotationInfo> annotations) {

    public JavaParameter(String name, String typeName) {
        this(name, typeName, List.of());
    }
}
