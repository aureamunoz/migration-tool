package dev.snowdrop.mtool.parser;

import java.util.function.Predicate;

import dev.snowdrop.mtool.model.parser.Query;

/**
 * A query as a tree of clauses combined with AND and OR, as written: {@code A AND B OR C} is {@code (A AND B) OR C}.
 * <p>
 * {@link QueryVisitor} gives the clauses in flat sets (simple, AND, OR): this tree keeps how they are combined, to
 * evaluate the query from the result of each clause.
 */
public sealed interface QueryExpression {

    /**
     * The value of the expression.
     *
     * @param matched true when the clause has matches
     */
    boolean evaluate(Predicate<Query> matched);

    record Clause(Query query) implements QueryExpression {
        @Override
        public boolean evaluate(Predicate<Query> matched) {
            return matched.test(query);
        }
    }

    record And(QueryExpression left, QueryExpression right) implements QueryExpression {
        @Override
        public boolean evaluate(Predicate<Query> matched) {
            return left.evaluate(matched) && right.evaluate(matched);
        }
    }

    record Or(QueryExpression left, QueryExpression right) implements QueryExpression {
        @Override
        public boolean evaluate(Predicate<Query> matched) {
            return left.evaluate(matched) || right.evaluate(matched);
        }
    }
}
