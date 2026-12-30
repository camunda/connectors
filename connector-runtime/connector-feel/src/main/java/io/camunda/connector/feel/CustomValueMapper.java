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

import static io.camunda.connector.feel.JacksonSupport.MAP_TYPE_REFERENCE;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.api.document.Document;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Period;
import java.time.ZonedDateTime;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.camunda.feel.syntaxtree.Val;
import org.camunda.feel.syntaxtree.ValContext;
import org.camunda.feel.syntaxtree.ValNull$;
import org.camunda.feel.syntaxtree.ZonedTime;
import org.camunda.feel.valuemapper.JavaCustomValueMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Value mapper for the embedded FEEL engine. Runs before feel-scala's default mapper.
 *
 * <p>It only lets through the types the default mapper turns into native FEEL values. Every other
 * object becomes {@code null}, so the default mapper's last resort, which wraps the object in a
 * context exposing its properties and public methods by reflection, is never reached. From such a
 * context an expression could walk to a class loader and run arbitrary code in the runtime.
 */
public class CustomValueMapper extends JavaCustomValueMapper {

  private static final Logger LOG = LoggerFactory.getLogger(CustomValueMapper.class);

  private final ObjectMapper objectMapper;

  public CustomValueMapper(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  @Override
  public Optional<Val> toValue(Object object, Function<Object, Val> innerValueMapper) {
    // TODO: Refactor in scope of https://github.com/camunda/team-connectors/issues/964
    if (object instanceof Document document) {
      // Make sure that documents are converted to references before accessing them in FEEL
      // expressions
      return Optional.of(
          innerValueMapper.apply(
              objectMapper.convertValue(document.reference(), MAP_TYPE_REFERENCE)));
    }
    if (object instanceof byte[] bytes) {
      // Same value the bytes have once written as a process variable
      return Optional.of(innerValueMapper.apply(Base64.getEncoder().encodeToString(bytes)));
    }
    if (object instanceof Byte b) {
      return Optional.of(innerValueMapper.apply(b.intValue()));
    }
    if (object instanceof Map<?, ?> map && LazyBinaryContext.hasBinaryEntry(map)) {
      return Optional.of(new ValContext(new LazyBinaryContext(map, innerValueMapper)));
    }
    if (isMappedByDefaultValueMapper(object)) {
      return Optional.empty();
    }
    LOG.debug(
        "Value of type {} is not supported in a FEEL expression and is mapped to null",
        object.getClass().getName());
    return Optional.of(ValNull$.MODULE$);
  }

  /** The types feel-scala's {@code DefaultValueMapper} maps to a FEEL value without reflection. */
  private static boolean isMappedByDefaultValueMapper(Object object) {
    return object == null
        || object instanceof Val
        || object instanceof String
        || object instanceof Boolean
        || object instanceof Short
        || object instanceof Integer
        || object instanceof Long
        || object instanceof Float
        || object instanceof Double
        || object instanceof BigDecimal
        || object instanceof BigInteger
        || object instanceof scala.math.BigDecimal
        || object instanceof scala.math.BigInt
        || object instanceof LocalDate
        || object instanceof LocalTime
        || object instanceof LocalDateTime
        || object instanceof ZonedDateTime
        || object instanceof OffsetDateTime
        || object instanceof OffsetTime
        || object instanceof ZonedTime
        || object instanceof Date
        || object instanceof Duration
        || object instanceof Period
        || object instanceof List<?>
        || object instanceof Map<?, ?>
        || object instanceof scala.collection.immutable.Seq<?>
        || object instanceof scala.collection.immutable.Map<?, ?>
        || object instanceof scala.Option<?>
        || object instanceof Enum<?>
        || object instanceof Throwable;
  }

  @Override
  public Optional<Object> unpackValue(Val value, Function<Val, Object> innerValueMapper) {
    return Optional.empty();
  }
}
