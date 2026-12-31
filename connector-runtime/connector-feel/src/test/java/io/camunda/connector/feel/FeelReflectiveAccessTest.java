/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.feel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.camunda.feel.FeelEngine;
import org.camunda.feel.impl.JavaValueMapper;
import org.camunda.feel.syntaxtree.ValNull$;
import org.camunda.feel.syntaxtree.ValString;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import scala.jdk.javaapi.CollectionConverters;

/**
 * FEEL expressions must never reach Java objects by reflection: from a raw object an expression can
 * walk to a class loader and run arbitrary code in the runtime.
 */
class FeelReflectiveAccessTest {

  private static final byte[] BINARY = {1, 2, 3};
  private static final String BINARY_BASE64 = "AQID";

  /** Walks from {@code response[1].bin} to the context class loader of a new thread. */
  private static final String CLASS_LOADER_CHAIN =
      "{c: response[1].bin.class, l: c.module.layer, pl: l.findLoader(\"java.sql\"), "
          + "tc: pl.loadClass(\"java.lang.Thread\"), t: tc.newInstance, cl: t.contextClassLoader, "
          + "n: cl.toString}.n";

  @Nested
  class LocalEvaluator {

    private final LocalFeelExpressionEvaluator evaluator = new LocalFeelExpressionEvaluator();
    private final Object context = Map.of("response", List.of(Map.of("bin", BINARY)));

    @Test
    void binaryValueIsSeenAsBase64String() {
      Object result = evaluator.evaluate("response[1].bin", context);

      assertThat(result).isEqualTo(BINARY_BASE64);
    }

    @Test
    void binaryValueExposesNoJavaClass() {
      Object result = evaluator.evaluate("response[1].bin.class.name", context);

      assertThat(result).isNull();
    }

    @Test
    void binaryValueCannotReachAClassLoader() {
      Throwable thrown = catchThrowable(() -> evaluator.evaluate(CLASS_LOADER_CHAIN, context));

      assertThat(thrown).isInstanceOf(FeelEngineWrapperException.class);
    }

    @Test
    void binaryValueInsideNestedListIsSeenAsBase64String() {
      Object nested = Map.of("response", List.of(Map.of("items", List.of(List.of(BINARY)))));

      Object result = evaluator.evaluate("response[1].items[1][1]", nested);

      assertThat(result).isEqualTo(BINARY_BASE64);
    }

    @Test
    void binaryValueIsBase64InJsonResult() {
      String json = evaluator.evaluateToJson("{b: response[1].bin}", context);

      assertThat(json).isEqualTo("{\"b\":\"" + BINARY_BASE64 + "\"}");
    }

    @Test
    void unreadBinaryValuesAreNotEncoded() {
      int size = 20_000_000;
      Object large = Map.of("response", List.of(Map.of("id", 1, "bin", new byte[size])));
      evaluator.evaluate("count(response)", context);
      var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

      long before = threads.getCurrentThreadAllocatedBytes();
      Object result = evaluator.evaluate("count(response)", large);
      long allocated = threads.getCurrentThreadAllocatedBytes() - before;

      assertThat(result).isEqualTo(1L);
      // Jackson's conversion copies the bytes once; Base64 would need at least 1.33x more
      assertThat(allocated).isLessThan(2L * size);
    }

    @Test
    void topLevelBinaryValueIsSeenAsBase64String() {
      Object result = evaluator.evaluate("bin", Map.of("bin", BINARY));

      assertThat(result).isEqualTo(BINARY_BASE64);
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '~',
        value = {
          "response",
          "response[id = 1]",
          "response[bin = \"AQID\"]",
          "for r in response return r",
          "for r in response return {id: r.id, bin: r.bin, bins: r.bins}",
          "[context put(response[1], \"id\", 1)]",
          "[context merge([response[1], {id: 1}])]",
          "[context(get entries(response[1]))]",
          "distinct values(concatenate(response, response))"
        })
    void binaryValuesNeverLeaveAnExpressionAsRawBytes(String expression) {
      var row = Map.of("id", 1, "bin", BINARY, "bins", List.of(BINARY));

      Object result = evaluator.evaluate(expression, Map.of("response", List.of(row)));

      assertThat(result)
          .isEqualTo(
              List.of(Map.of("id", 1L, "bin", BINARY_BASE64, "bins", List.of(BINARY_BASE64))));
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
          "response[1] = {bin: \"AQID\"}",
          "list contains(response, target)",
          "list contains([target], response[1])"
        })
    void contextsWithBinaryValuesAreEqualToTheirBase64Counterpart(String expression) {
      Object result =
          evaluator.evaluate(expression, context, Map.of("target", Map.of("bin", BINARY_BASE64)));

      assertThat(result).isEqualTo(true);
    }

    @Test
    void missingEntryNextToABinaryValueIsNull() {
      assertThat((Object) evaluator.evaluate("response[1].missing", context)).isNull();
    }
  }

  @Nested
  class ValueMapper {

    private final CustomValueMapper mapper =
        new CustomValueMapper(ConnectorsObjectMapperSupplier.getCopy());

    /** An engine without the context sanitiser, so raw objects reach the value mapper. */
    private final FeelEngine engine =
        new FeelEngine.Builder()
            .customValueMapper(new JavaValueMapper())
            .customValueMapper(mapper)
            .build();

    private Object eval(String expression, Object value) {
      var context = new HashMap<String, Object>();
      context.put("x", value);
      var result =
          engine.evalExpression(
              expression,
              scala.collection.immutable.Map.from(CollectionConverters.asScala(context)));
      assertThat(result.isRight()).as("evaluation of %s succeeds", expression).isTrue();
      return result.right().get();
    }

    @Test
    void unknownObjectIsMappedToNull() {
      assertThat(mapper.toValue(new Thread(), v -> null)).contains(ValNull$.MODULE$);
      assertThat(mapper.toValue(new StringBuilder("x"), v -> null)).contains(ValNull$.MODULE$);
      assertThat(mapper.toValue(new Object[] {"x"}, v -> null)).contains(ValNull$.MODULE$);
    }

    @Test
    void binaryIsMappedToBase64String() {
      assertThat(mapper.toValue(BINARY, v -> new ValString((String) v)))
          .contains(new ValString(BINARY_BASE64));
    }

    @Test
    void binaryIsEncodedOnlyOnce() {
      var mapped = (ValString) mapper.toValue(BINARY, v -> null).orElseThrow();

      assertThat(mapped.value()).isSameAs(mapped.value());
    }

    @Test
    void mappedBinaryEqualsTheSameStringInBothDirections() {
      var mapped = mapper.toValue(BINARY, v -> null).orElseThrow();
      var string = new ValString(BINARY_BASE64);

      assertThat(mapped).isEqualTo(string).hasSameHashCodeAs(string);
      assertThat(string).isEqualTo(mapped);
    }

    @Test
    void supportedTypesAreLeftToTheDefaultMapper() {
      assertThat(mapper.toValue("s", v -> null)).isEmpty();
      assertThat(mapper.toValue(1, v -> null)).isEmpty();
      assertThat(mapper.toValue(true, v -> null)).isEmpty();
      assertThat(mapper.toValue(Map.of(), v -> null)).isEmpty();
      assertThat(mapper.toValue(new ArrayList<>(), v -> null)).isEmpty();
      assertThat(mapper.toValue(java.time.LocalDate.now(), v -> null)).isEmpty();
    }

    @Test
    void rawObjectExposesNoJavaClass() {
      assertThat(eval("x.class.name", new StringBuilder("x"))).isNull();
      assertThat(eval("x.class.name", BINARY)).isNull();
      assertThat(eval("x", BINARY)).isEqualTo(BINARY_BASE64);
    }

    @Test
    void rawObjectNestedInMapExposesNoJavaClass() {
      assertThat(eval("x.inner.class.name", Map.of("inner", new StringBuilder("x")))).isNull();
    }
  }
}
