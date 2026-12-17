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
 * @param parameters path, query, header and cookie parameters. Every variable of the path template is a
 *        path parameter, with a null type when the method does not declare it
 * @param openParameters true when request values are also bound to an object (Spring model attribute,
 *        Jakarta REST {@code @BeanParam}): the list of query and form parameters is then not complete
 * @param requestBodyType type of the request body, or null
 * @param returnType Java return type as written in the source
 * @param view true when the endpoint renders a page: a Spring MVC view name or {@code ModelAndView},
 *        or a Qute {@code TemplateInstance}. The page itself is checked by the ui validator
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
        boolean openParameters,
        String requestBodyType,
        String returnType,
        boolean view,
        Set<String> consumes,
        Set<String> produces) {

    public static final String ANY_METHOD = "ANY";

    public String location() {
        return className + "." + methodName + "()";
    }
}
