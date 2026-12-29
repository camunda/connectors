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
package io.camunda.connector.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class EitherTest {

  private final Either<String, Integer> right = Either.right(1);
  private final Either<String, Integer> left = Either.left("error");

  @Nested
  class Access {

    @Test
    void rightExposesItsValue() {
      assertThat(right.isRight()).isTrue();
      assertThat(right.isLeft()).isFalse();
      assertThat(right.get()).isEqualTo(1);
      assertThat(right.getOrElse(2)).isEqualTo(1);
      assertThatThrownBy(right::getLeft).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void leftExposesItsValue() {
      assertThat(left.isLeft()).isTrue();
      assertThat(left.isRight()).isFalse();
      assertThat(left.getLeft()).isEqualTo("error");
      assertThat(left.getOrElse(2)).isEqualTo(2);
      assertThatThrownBy(left::get).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void equalsByValue() {
      assertThat(right).isEqualTo(Either.right(1)).isNotEqualTo(Either.left(1));
      assertThat(left).isEqualTo(Either.left("error"));
    }
  }

  @Nested
  class Transformations {

    @Test
    void mapTouchesOnlyRight() {
      assertThat(right.map(i -> i + 1)).isEqualTo(Either.right(2));
      assertThat(left.map(i -> i + 1)).isEqualTo(left);
    }

    @Test
    void mapLeftTouchesOnlyLeft() {
      assertThat(left.mapLeft(String::length)).isEqualTo(Either.left(5));
      assertThat(right.mapLeft(String::length)).isEqualTo(right);
    }

    @Test
    void flatMapChainsRightAndShortCircuitsOnLeft() {
      assertThat(right.flatMap(i -> Either.right(i + 1))).isEqualTo(Either.right(2));
      assertThat(right.flatMap(i -> Either.left("bad " + i))).isEqualTo(Either.left("bad 1"));
      assertThat(left.flatMap(i -> Either.right(i + 1))).isEqualTo(left);
    }

    @Test
    void foldPicksTheMatchingFunction() {
      assertThat(right.<String>fold(l -> "left " + l, r -> "right " + r)).isEqualTo("right 1");
      assertThat(left.<String>fold(l -> "left " + l, r -> "right " + r)).isEqualTo("left error");
    }
  }

  @Nested
  class SideEffects {

    private final List<Object> seen = new ArrayList<>();

    @Test
    void thenDoRunsOnRightAndReturnsSameEither() {
      assertThat(right.thenDo(seen::add)).isSameAs(right);
      assertThat(left.thenDo(seen::add)).isSameAs(left);
      assertThat(seen).containsExactly(1);
    }

    @Test
    void ifRightAndIfLeftRunOnlyOnTheirSide() {
      right.ifRight(seen::add);
      right.ifLeft(seen::add);
      left.ifRight(seen::add);
      left.ifLeft(seen::add);
      assertThat(seen).containsExactly(1, "error");
    }

    @Test
    void ifRightOrLeftRunsTheMatchingAction() {
      right.ifRightOrLeft(r -> seen.add("right " + r), l -> seen.add("left " + l));
      left.ifRightOrLeft(r -> seen.add("right " + r), l -> seen.add("left " + l));
      assertThat(seen).containsExactly("right 1", "left error");
    }
  }

  @Nested
  class OfOptional {

    @Test
    void presentBecomesRight() {
      assertThat(Either.ofOptional(Optional.of(1)).orElse("missing")).isEqualTo(Either.right(1));
    }

    @Test
    void emptyBecomesLeft() {
      assertThat(Either.ofOptional(Optional.empty()).orElse("missing"))
          .isEqualTo(Either.left("missing"));
    }
  }

  @Nested
  class Collectors {

    @Test
    void collectorGathersAllRightsWhenThereIsNoLeft() {
      var result =
          Stream.<Either<String, Integer>>of(Either.right(1), Either.right(2))
              .collect(Either.collector());
      assertThat(result).isEqualTo(Either.right(List.of(1, 2)));
    }

    @Test
    void collectorGathersAllLeftsWhenThereIsOne() {
      var result =
          Stream.<Either<String, Integer>>of(Either.right(1), Either.left("a"), Either.left("b"))
              .collect(Either.collector());
      assertThat(result).isEqualTo(Either.left(List.of("a", "b")));
    }

    @Test
    void collectorFoldingLeftKeepsTheFirstLeft() {
      var result =
          Stream.<Either<String, Integer>>of(Either.right(1), Either.left("a"), Either.left("b"))
              .collect(Either.collectorFoldingLeft());
      assertThat(result).isEqualTo(Either.left("a"));
    }

    @Test
    void collectorFoldingLeftGathersAllRightsWhenThereIsNoLeft() {
      var result =
          Stream.<Either<String, Integer>>of(Either.right(1), Either.right(2))
              .collect(Either.collectorFoldingLeft());
      assertThat(result).isEqualTo(Either.right(List.of(1, 2)));
    }

    @Test
    void collectorsKeepEncounterOrderInParallelStreams() {
      var result =
          IntStream.range(0, 1_000)
              .parallel()
              .mapToObj(i ->
                  i % 100 == 7
                      ? Either.<Integer, Integer>left(i)
                      : Either.<Integer, Integer>right(i))
              .collect(Either.collectorFoldingLeft());
      assertThat(result).isEqualTo(Either.left(7));
    }
  }
}
