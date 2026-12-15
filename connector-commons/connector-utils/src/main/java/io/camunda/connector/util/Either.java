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

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collector;
import org.jspecify.annotations.Nullable;

/**
 * A value that is one of two things: a {@link Left} or a {@link Right}. By convention a right holds
 * the result of an operation that succeeded and a left holds the reason it failed.
 *
 * <p>Operations chain on the right and pass a left through untouched, so the first failure in a
 * chain is the one that comes out at the end:
 *
 * <pre>{@code
 * parse(input)                       // Either<String, Integer>
 *     .map(n -> n * 2)               // runs only on a right
 *     .flatMap(this::checkInRange)   // may turn a right into a left
 *     .fold(error -> "failed: " + error, n -> "got " + n);
 * }</pre>
 *
 * <p>The API follows the {@code Either} of camunda/camunda ({@code io.camunda.zeebe.util.Either}),
 * so code reads the same in both repositories.
 *
 * @param <L> the type of the left (failure) value
 * @param <R> the type of the right (success) value
 */
public sealed interface Either<L extends @Nullable Object, R extends @Nullable Object> {

  /** Returns a right holding the given value. */
  static <L extends @Nullable Object, R extends @Nullable Object> Either<L, R> right(R value) {
    return new Right<>(value);
  }

  /** Returns a left holding the given value. */
  static <L extends @Nullable Object, R extends @Nullable Object> Either<L, R> left(L value) {
    return new Left<>(value);
  }

  /**
   * Starts turning an {@link Optional} into an {@code Either}: a present value becomes a right, and
   * an empty optional becomes the left passed to {@link EitherOptional#orElse(Object)}.
   *
   * <pre>{@code
   * Either.ofOptional(findUser(id)).orElse("no user " + id);
   * }</pre>
   */
  @SuppressWarnings("OptionalUsedAsFieldOrParameterType")
  static <R extends @Nullable Object> EitherOptional<R> ofOptional(Optional<R> optional) {
    return new EitherOptional<>(optional);
  }

  /**
   * Collects a stream of eithers into one: a right of every right value when there is no left, or a
   * left of every left value as soon as there is at least one.
   */
  static <L extends @Nullable Object, R extends @Nullable Object>
      Collector<Either<L, R>, ?, Either<List<L>, List<R>>> collector() {
    return Collector.<Either<L, R>, EitherAccumulator<L, R>, Either<List<L>, List<R>>>of(
        () -> new EitherAccumulator<>(false),
        EitherAccumulator::add,
        EitherAccumulator::merge,
        acc -> acc.lefts.isEmpty() ? right(acc.rights) : left(acc.lefts));
  }

  /**
   * Collects a stream of eithers into one: a right of every right value when there is no left, or
   * the first left encountered otherwise.
   */
  static <L extends @Nullable Object, R extends @Nullable Object>
      Collector<Either<L, R>, ?, Either<L, List<R>>> collectorFoldingLeft() {
    return Collector.<Either<L, R>, EitherAccumulator<L, R>, Either<L, List<R>>>of(
        () -> new EitherAccumulator<>(true),
        EitherAccumulator::add,
        EitherAccumulator::merge,
        acc -> acc.lefts.isEmpty() ? right(acc.rights) : left(acc.lefts.get(0)));
  }

  boolean isRight();

  boolean isLeft();

  /**
   * Returns the right value.
   *
   * @throws NoSuchElementException if this is a left
   */
  R get();

  /** Returns the right value, or {@code defaultValue} if this is a left. */
  R getOrElse(R defaultValue);

  /**
   * Returns the left value.
   *
   * @throws NoSuchElementException if this is a right
   */
  L getLeft();

  /** Applies {@code mapper} to a right value; a left is returned as is. */
  <T extends @Nullable Object> Either<L, T> map(Function<? super R, ? extends T> mapper);

  /** Applies {@code mapper} to a left value; a right is returned as is. */
  <T extends @Nullable Object> Either<T, R> mapLeft(Function<? super L, ? extends T> mapper);

  /**
   * Replaces a right with the either {@code mapper} returns for its value, which can be a left; a
   * left is returned as is.
   */
  <T extends @Nullable Object> Either<L, T> flatMap(
      Function<? super R, ? extends Either<L, T>> mapper);

  /** Runs {@code action} on a right value, then returns this either unchanged, for chaining. */
  Either<L, R> thenDo(Consumer<R> action);

  /** Runs {@code action} on a right value; does nothing for a left. */
  void ifRight(Consumer<R> action);

  /** Runs {@code action} on a left value; does nothing for a right. */
  void ifLeft(Consumer<L> action);

  /** Runs {@code rightAction} on a right value, or {@code leftAction} on a left value. */
  void ifRightOrLeft(Consumer<R> rightAction, Consumer<L> leftAction);

  /** Turns either side into one value: {@code leftFn} for a left, {@code rightFn} for a right. */
  <T extends @Nullable Object> T fold(
      Function<? super L, ? extends T> leftFn, Function<? super R, ? extends T> rightFn);

  record Right<L extends @Nullable Object, R extends @Nullable Object>(R value)
      implements Either<L, R> {

    @Override
    public boolean isRight() {
      return true;
    }

    @Override
    public boolean isLeft() {
      return false;
    }

    @Override
    public R get() {
      return value;
    }

    @Override
    public R getOrElse(R defaultValue) {
      return value;
    }

    @Override
    public L getLeft() {
      throw new NoSuchElementException("Expected a left, but this is a right");
    }

    @Override
    public <T extends @Nullable Object> Either<L, T> map(Function<? super R, ? extends T> mapper) {
      return new Right<>(mapper.apply(value));
    }

    @Override
    public <T extends @Nullable Object> Either<T, R> mapLeft(
        Function<? super L, ? extends T> mapper) {
      return new Right<>(value);
    }

    @Override
    public <T extends @Nullable Object> Either<L, T> flatMap(
        Function<? super R, ? extends Either<L, T>> mapper) {
      return mapper.apply(value);
    }

    @Override
    public Either<L, R> thenDo(Consumer<R> action) {
      action.accept(value);
      return this;
    }

    @Override
    public void ifRight(Consumer<R> action) {
      action.accept(value);
    }

    @Override
    public void ifLeft(Consumer<L> action) {}

    @Override
    public void ifRightOrLeft(Consumer<R> rightAction, Consumer<L> leftAction) {
      rightAction.accept(value);
    }

    @Override
    public <T extends @Nullable Object> T fold(
        Function<? super L, ? extends T> leftFn, Function<? super R, ? extends T> rightFn) {
      return rightFn.apply(value);
    }
  }

  record Left<L extends @Nullable Object, R extends @Nullable Object>(L value)
      implements Either<L, R> {

    @Override
    public boolean isRight() {
      return false;
    }

    @Override
    public boolean isLeft() {
      return true;
    }

    @Override
    public R get() {
      throw new NoSuchElementException("Expected a right, but this is a left");
    }

    @Override
    public R getOrElse(R defaultValue) {
      return defaultValue;
    }

    @Override
    public L getLeft() {
      return value;
    }

    @Override
    public <T extends @Nullable Object> Either<L, T> map(Function<? super R, ? extends T> mapper) {
      return new Left<>(value);
    }

    @Override
    public <T extends @Nullable Object> Either<T, R> mapLeft(
        Function<? super L, ? extends T> mapper) {
      return new Left<>(mapper.apply(value));
    }

    @Override
    public <T extends @Nullable Object> Either<L, T> flatMap(
        Function<? super R, ? extends Either<L, T>> mapper) {
      return new Left<>(value);
    }

    @Override
    public Either<L, R> thenDo(Consumer<R> action) {
      return this;
    }

    @Override
    public void ifRight(Consumer<R> action) {}

    @Override
    public void ifLeft(Consumer<L> action) {
      action.accept(value);
    }

    @Override
    public void ifRightOrLeft(Consumer<R> rightAction, Consumer<L> leftAction) {
      leftAction.accept(value);
    }

    @Override
    public <T extends @Nullable Object> T fold(
        Function<? super L, ? extends T> leftFn, Function<? super R, ? extends T> rightFn) {
      return leftFn.apply(value);
    }
  }

  /** The intermediate step of {@link Either#ofOptional(Optional)}. */
  @SuppressWarnings("OptionalUsedAsFieldOrParameterType")
  record EitherOptional<R extends @Nullable Object>(Optional<R> optional) {

    /** Returns a right of the optional's value if present, otherwise a left of {@code left}. */
    public <L extends @Nullable Object> Either<L, R> orElse(L left) {
      return optional.<Either<L, R>>map(Either::right).orElseGet(() -> Either.left(left));
    }
  }
}

/** Mutable container {@link Either}'s collectors fill. */
final class EitherAccumulator<L extends @Nullable Object, R extends @Nullable Object> {
  final List<L> lefts = new ArrayList<>();
  final List<R> rights = new ArrayList<>();
  private final boolean firstLeftOnly;

  EitherAccumulator(boolean firstLeftOnly) {
    this.firstLeftOnly = firstLeftOnly;
  }

  void add(Either<L, R> next) {
    next.ifRightOrLeft(rights::add, this::addLeft);
  }

  EitherAccumulator<L, R> merge(EitherAccumulator<L, R> other) {
    other.lefts.forEach(this::addLeft);
    rights.addAll(other.rights);
    return this;
  }

  private void addLeft(L left) {
    if (!firstLeftOnly || lefts.isEmpty()) {
      lefts.add(left);
    }
  }
}
