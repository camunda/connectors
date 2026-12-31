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
