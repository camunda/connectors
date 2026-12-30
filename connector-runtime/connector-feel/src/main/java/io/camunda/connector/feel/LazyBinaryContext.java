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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.camunda.feel.context.Context;
import org.camunda.feel.context.FunctionProvider;
import org.camunda.feel.context.FunctionProvider.EmptyFunctionProvider$;
import org.camunda.feel.context.VariableProvider;
import org.camunda.feel.syntaxtree.Val;
import scala.Option;
import scala.collection.Iterable;
import scala.jdk.javaapi.CollectionConverters;

/**
 * FEEL context of a map with binary entries, which are converted only when the expression reads
 * them. The default value mapper converts all entries of a map up front, so an expression that only
 * counts rows would hold the Base64 string of every binary column in memory.
 *
 * <p>Entries always leave this context as FEEL values, never as raw {@code byte[]}.
 */
final class LazyBinaryContext implements Context, VariableProvider {

  /** Entries are either already converted ({@link Val}) or binary and still to be converted. */
  private final Map<String, Object> entries = new LinkedHashMap<>();

  private final Function<Object, Val> valueMapper;

  LazyBinaryContext(final Map<?, ?> map, final Function<Object, Val> valueMapper) {
    this.valueMapper = valueMapper;
    map.forEach((key, value) ->
        entries.put(String.valueOf(key), containsBinary(value) ? value : valueMapper.apply(value)));
  }

  static boolean hasBinaryEntry(final Map<?, ?> map) {
    return map.values().stream().anyMatch(LazyBinaryContext::containsBinary);
  }

  /** Does not look into nested maps: they get their own context. */
  private static boolean containsBinary(final Object value) {
    return value instanceof byte[]
        || value instanceof List<?> list
            && list.stream().anyMatch(LazyBinaryContext::containsBinary);
  }

  @Override
  public VariableProvider variableProvider() {
    return this;
  }

  @Override
  public FunctionProvider functionProvider() {
    return EmptyFunctionProvider$.MODULE$;
  }

  @Override
  public Option<Object> getVariable(final String name) {
    return Option.apply(entries.get(name)).map(valueMapper::apply);
  }

  @Override
  public Iterable<String> keys() {
    return CollectionConverters.asScala(entries.keySet());
  }
}
