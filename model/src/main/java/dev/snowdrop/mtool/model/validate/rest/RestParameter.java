package dev.snowdrop.mtool.model.validate.rest;

/**
 * A request parameter bound from the HTTP request.
 *
 * @param kind where the value comes from
 * @param name the name in the request (path template variable, query or header name)
 * @param type the Java type, as written in the source, or null when it is not declared
 */
public record RestParameter(Kind kind, String name, String type) {

    public enum Kind {
        PATH,
        /** Query string or form field: Spring {@code @RequestParam} binds both. */
        QUERY,
        HEADER,
        COOKIE
    }
}
