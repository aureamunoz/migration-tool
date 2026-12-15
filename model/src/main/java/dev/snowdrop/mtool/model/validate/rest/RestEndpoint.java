package dev.snowdrop.mtool.model.validate.rest;

import java.util.List;
import java.util.Set;

/**
 * One HTTP operation exposed by a Spring controller or a JAX-RS resource.
 *
 * @param className simple name of the class that declares the method
 * @param methodName Java method name
 * @param httpMethod GET, POST, ... or {@link #ANY_METHOD} when Spring maps every verb
 * @param path full path (class path + method path), or the raw expression when it is not a literal
 * @param pathResolved false when the path uses a constant or an expression we cannot evaluate
 * @param parameters path, query, header and cookie parameters
 * @param requestBodyType type of the request body, or null
 * @param returnType Java return type as written in the source
 * @param consumes media types, empty when not declared
 * @param produces media types, empty when not declared
 */
public record RestEndpoint(
        String className,
        String methodName,
        String httpMethod,
        String path,
        boolean pathResolved,
        List<RestParameter> parameters,
        String requestBodyType,
        String returnType,
        Set<String> consumes,
        Set<String> produces) {

    public static final String ANY_METHOD = "ANY";

    public String location() {
        return className + "." + methodName + "()";
    }
}
