package org.github.hoorf.logger.parse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.SpelEvaluationException;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Covers the SpEL evaluation semantics that ParseService relies on when resolving
 * param expressions such as {@code #order.id}.
 */
class LogRecordExpressionEvaluatorTest {

    private final ExpressionParser parser = new SpelExpressionParser();
    private StandardEvaluationContext context;

    public static class Order {
        private String id = "17208";
        private Discount discount = new Discount();

        public String getId() {
            return id;
        }

        public Discount getDiscount() {
            return discount;
        }
    }

    public static class Discount {
        private Integer discountAmount = 100;

        public Integer getDiscountAmount() {
            return discountAmount;
        }
    }

    @BeforeEach
    void setUp() {
        context = new StandardEvaluationContext();
        context.setVariable("order", new Order());
        context.setVariable("orderNo", "123");
        context.setVariable("nullVar", null);
    }

    @Test
    void evaluatesVariableExpressionToString() {
        assertThat(parser.parseExpression("#orderNo").getValue(context, String.class)).isEqualTo("123");
    }

    @Test
    void evaluatesNestedPropertyPath() {
        assertThat(parser.parseExpression("#order.id").getValue(context, String.class)).isEqualTo("17208");
    }

    @Test
    void convertsNonStringPropertyToRequestedStringType() {
        assertThat(parser.parseExpression("#order.discount.discountAmount").getValue(context, String.class))
                .isEqualTo("100");
        assertThat(parser.parseExpression("#order.discount.discountAmount").getValue(context))
                .isEqualTo(100);
    }

    @Test
    void missingVariableEvaluatesToNull() {
        assertThat(parser.parseExpression("#missing").getValue(context, String.class)).isNull();
    }

    @Test
    void nullVariableEvaluatesToNull() {
        assertThat(parser.parseExpression("#nullVar").getValue(context, String.class)).isNull();
    }

    @Test
    void unknownPropertyOnVariableThrowsSpelEvaluationException() {
        assertThatThrownBy(() -> parser.parseExpression("#order.noSuchProperty").getValue(context, String.class))
                .isInstanceOf(SpelEvaluationException.class);
    }
}
