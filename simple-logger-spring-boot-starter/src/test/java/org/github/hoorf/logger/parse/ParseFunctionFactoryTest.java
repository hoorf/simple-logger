package org.github.hoorf.logger.parse;

import org.assertj.core.util.Lists;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

public class ParseFunctionFactoryTest {

    @Test
    public void noFunctionBeanDoesNotThrow() {
        ParseFunctionFactory factory = new ParseFunctionFactory(null);
        assertThat(factory.getFunction("anything")).isNull();
        assertThat(factory.isBeforeFunction("anything")).isFalse();
        assertThatCode(() -> factory.getFunction(null)).doesNotThrowAnyException();

        ParseFunctionFactory emptyFactory = new ParseFunctionFactory(Collections.emptyList());
        assertThat(emptyFactory.getFunction("anything")).isNull();
        assertThat(emptyFactory.isBeforeFunction("anything")).isFalse();
    }

    @Test
    public void emptyFunctionNameIsSkipped() {
        ParseFunctionFactory factory = new ParseFunctionFactory(Lists.newArrayList(new IParseFunction() {
            @Override
            public String functionName() {
                return "";
            }

            @Override
            public String apply(String value) {
                return value;
            }
        }));
        assertThat(factory.getFunction("")).isNull();
        assertThat(factory.getFunction(null)).isNull();
        assertThat(factory.isBeforeFunction(null)).isFalse();
    }

    @Test
    public void registeredFunctionIsResolvable() {
        ParseFunctionFactory factory = new ParseFunctionFactory(Lists.newArrayList(new SearchNoFunction()));
        assertThat(factory.getFunction("searchNo")).isNotNull();
        assertThat(factory.getFunction("searchNo").apply("1")).isEqualTo("查询号为: 1");
        assertThat(factory.isBeforeFunction("searchNo")).isFalse();
    }

    @Test
    public void duplicateFunctionNameLastRegisteredWins() {
        IParseFunction first = new IParseFunction() {
            @Override
            public String functionName() {
                return "dup";
            }

            @Override
            public String apply(String value) {
                return "first";
            }
        };
        IParseFunction last = new IParseFunction() {
            @Override
            public String functionName() {
                return "dup";
            }

            @Override
            public String apply(String value) {
                return "last";
            }
        };
        ParseFunctionFactory factory = new ParseFunctionFactory(Lists.newArrayList(first, last));
        assertThat(factory.getFunction("dup").apply("")).isEqualTo("last");
    }
}
