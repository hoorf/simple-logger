package org.github.hoorf.logger.parse;

import org.github.hoorf.logger.testsupport.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class ParseFunctionFactoryTest {

    private LogCapture capture;

    private static IParseFunction function(String name) {
        return new IParseFunction() {
            @Override
            public String functionName() {
                return name;
            }

            @Override
            public String apply(String value) {
                return name + ":" + value;
            }
        };
    }

    private static IParseFunction function(String name, String resultPrefix) {
        return new IParseFunction() {
            @Override
            public String functionName() {
                return name;
            }

            @Override
            public String apply(String value) {
                return resultPrefix + value;
            }
        };
    }

    private static IParseFunction beforeFunction(String name) {
        return new IParseFunction() {
            @Override
            public boolean executeBefore() {
                return true;
            }

            @Override
            public String functionName() {
                return name;
            }

            @Override
            public String apply(String value) {
                return value;
            }
        };
    }

    @BeforeEach
    void setUp() {
        capture = new LogCapture(ParseFunctionFactory.class);
    }

    @AfterEach
    void tearDown() {
        capture.close();
    }

    @Test
    void registersFunctionsByFunctionName() {
        ParseFunctionFactory factory = new ParseFunctionFactory(Arrays.asList(
                new SearchNoFunction(),
                function("other")));

        assertThat(factory.getFunction("searchNo")).isInstanceOf(SearchNoFunction.class);
        assertThat(factory.getFunction("searchNo").apply("123")).isEqualTo("查询号为: 123");
        assertThat(factory.getFunction("other")).isNotNull();
        assertThat(factory.getFunction("other").apply("x")).isEqualTo("other:x");
    }

    @Test
    void returnsNullForUnknownFunctionName() {
        ParseFunctionFactory factory = new ParseFunctionFactory(Collections.singletonList(function("known")));

        assertThat(factory.getFunction("unknown")).isNull();
        assertThat(factory.getFunction(null)).isNull();
    }

    @Test
    void ignoresFunctionsWithEmptyOrNullFunctionName() {
        ParseFunctionFactory factory = new ParseFunctionFactory(Arrays.asList(
                function(""),
                function(null),
                function("   "),
                function("valid")));

        assertThat(factory.getFunction("")).isNull();
        assertThat(factory.getFunction(null)).isNull();
        assertThat(factory.getFunction("   ")).isNull();
        assertThat(factory.getFunction("valid")).isNotNull();
    }

    @Test
    void factoryWithOnlyEmptyNamedFunctionsReturnsNullWithoutThrowing() {
        ParseFunctionFactory factory = new ParseFunctionFactory(Collections.singletonList(function("")));

        assertThat(factory.getFunction("anything")).isNull();
        assertThat(factory.isBeforeFunction("anything")).isFalse();
        assertThat(factory.isBeforeFunction(null)).isFalse();
    }

    @Test
    void duplicateFunctionNameLastRegistrationWinsAndLogsWarn() {
        ParseFunctionFactory factory = new ParseFunctionFactory(Arrays.asList(
                function("dup", "first:"),
                function("dup", "second:")));

        assertThat(factory.getFunction("dup")).isNotNull();
        assertThat(factory.getFunction("dup").apply("x")).isEqualTo("second:x");
        assertThat(capture.warnMessages())
                .anyMatch(message -> message.contains("Duplicate IParseFunction name [dup]"));
    }

    @Test
    void isBeforeFunctionReflectsExecuteBeforeFlag() {
        ParseFunctionFactory factory = new ParseFunctionFactory(Arrays.asList(
                beforeFunction("before"),
                function("after")));

        assertThat(factory.isBeforeFunction("before")).isTrue();
        assertThat(factory.isBeforeFunction("after")).isFalse();
        assertThat(factory.isBeforeFunction("unknown")).isFalse();
    }

    @Test
    void emptyFunctionListGivesEmptyMapAndSafeLookups() {
        assertThatCode(() -> new ParseFunctionFactory(Collections.emptyList())).doesNotThrowAnyException();

        ParseFunctionFactory factory = new ParseFunctionFactory(Collections.emptyList());

        assertThat(factory.getFunction("any")).isNull();
        assertThat(factory.getFunction(null)).isNull();
        assertThat(factory.isBeforeFunction("any")).isFalse();
        assertThat(capture.errorMessages()).isEmpty();
    }

    @Test
    void nullFunctionListGivesEmptyMapAndSafeLookups() {
        assertThatCode(() -> new ParseFunctionFactory(null)).doesNotThrowAnyException();

        ParseFunctionFactory factory = new ParseFunctionFactory((List<IParseFunction>) null);

        assertThat(factory.getFunction("any")).isNull();
        assertThat(factory.getFunction(null)).isNull();
        assertThat(factory.isBeforeFunction("any")).isFalse();
        assertThat(capture.errorMessages()).isEmpty();
    }

    @Test
    void nullFunctionElementIsSkipped() {
        ParseFunctionFactory factory = new ParseFunctionFactory(Arrays.asList(
                null,
                function("valid")));

        assertThat(factory.getFunction("valid")).isNotNull();
        assertThat(factory.getFunction("valid").apply("x")).isEqualTo("valid:x");
        assertThat(capture.errorMessages()).isEmpty();
    }
}
