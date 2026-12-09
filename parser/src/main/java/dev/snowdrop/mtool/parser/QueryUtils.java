package dev.snowdrop.mtool.parser;

import dev.snowdrop.mtool.parser.antlr.QueryLexer;
import dev.snowdrop.mtool.parser.antlr.QueryParser;
import java.util.ArrayList;
import java.util.List;

import dev.snowdrop.mtool.model.parser.Query;
import org.antlr.v4.runtime.ANTLRInputStream;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.tree.ParseTree;

public class QueryUtils {

    /*

     */
    public static QueryVisitor parseAndVisit(String query) {
        try {
            ANTLRInputStream input = new ANTLRInputStream(query);
            QueryLexer lexer = new QueryLexer(input);
            CommonTokenStream tokens = new CommonTokenStream(lexer);

            QueryParser parser = new QueryParser(tokens);
            ParseTree tree = parser.searchQuery();

            // Create and use the visitor
            QueryVisitor visitor = new QueryVisitor();
            visitor.visit(tree);

            return visitor;
        } catch (Exception e) {
            System.err.println("Error parsing query: " + query);
            e.printStackTrace();
            return new QueryVisitor();
        }
    }

    /**
     * A query parsed without syntax error: its clauses (see {@link QueryVisitor}) and how they are combined.
     */
    public record StrictQuery(QueryVisitor visitor, QueryExpression expression) {
    }

    /**
     * Parses the query and fails on the first syntax error. {@link #parseAndVisit(String)} recovers from the syntax
     * errors: e.g. it ignores the text after a valid clause, such as a lowercase {@code and}.
     *
     * @throws IllegalArgumentException when the query has a syntax error
     */
    public static StrictQuery parseStrict(String query) {
        List<String> errors = new ArrayList<>();
        BaseErrorListener listener = new BaseErrorListener() {
            @Override
            public void syntaxError(Recognizer<?, ?> recognizer, Object offendingSymbol, int line,
                    int charPositionInLine, String msg, RecognitionException e) {
                errors.add("line " + line + ":" + charPositionInLine + " " + msg);
            }
        };
        QueryLexer lexer = new QueryLexer(CharStreams.fromString(query));
        lexer.removeErrorListeners();
        lexer.addErrorListener(listener);
        QueryParser parser = new QueryParser(new CommonTokenStream(lexer));
        parser.removeErrorListeners();
        parser.addErrorListener(listener);
        QueryParser.SearchQueryContext tree = parser.searchQuery();
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException("syntax error in the query '" + query + "': " + String.join(", ", errors));
        }
        QueryVisitor visitor = new QueryVisitor();
        visitor.visit(tree);
        return new StrictQuery(visitor, expression(tree.operation()));
    }

    private static QueryExpression expression(QueryParser.OperationContext operation) {
        if (operation instanceof QueryParser.AndOperationContext and) {
            return new QueryExpression.And(expression(and.operation(0)), expression(and.operation(1)));
        }
        if (operation instanceof QueryParser.OrOperationContext or) {
            return new QueryExpression.Or(expression(or.operation(0)), expression(or.operation(1)));
        }
        // A simple clause: the same Query as the one of the visitor
        Query query = new QueryVisitor().visitSimpleClause((QueryParser.SimpleClauseContext) operation).iterator().next();
        return new QueryExpression.Clause(query);
    }
}
