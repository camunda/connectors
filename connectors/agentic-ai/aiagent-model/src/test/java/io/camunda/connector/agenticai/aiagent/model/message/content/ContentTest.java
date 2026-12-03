/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.message.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.camunda.connector.api.document.Document;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class ContentTest {

  @Nested
  class BlocksOf {

    @Test
    void stringContentBecomesSingleTextContent() {
      assertThat(Content.blocksOf("hello")).containsExactly(TextContent.textContent("hello"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void nullOrBlankStringContentBecomesEmptyList(String content) {
      assertThat(Content.blocksOf(content)).isEmpty();
    }

    @Test
    void mapContentBecomesSingleObjectContentPreservingTheMap() {
      Map<String, Object> map = Map.of("key", "value", "count", 3);
      assertThat(Content.blocksOf(map)).containsExactly(ObjectContent.objectContent(map));
    }

    @Test
    void listContentBecomesSingleObjectContentPreservingTheList() {
      List<String> list = List.of("a", "b", "c");
      assertThat(Content.blocksOf(list)).containsExactly(ObjectContent.objectContent(list));
    }

    @Test
    void documentContentBecomesSingleDocumentContent() {
      // a bare Document is lifted to a first-class DocumentContent, matching every other
      // content-lift path; the native tool-result converters (not this lift) are responsible for
      // not double-sending it against the composer's synthetic <doc/> fallback message
      Document document = mock(Document.class);
      assertThat(Content.blocksOf(document))
          .containsExactly(DocumentContent.documentContent(document));
    }
  }
}
