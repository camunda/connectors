/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.document;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.aiagent.model.message.MessageId;
import io.camunda.connector.document.jackson.DocumentReferenceModel.CamundaDocumentMetadataModel;
import io.camunda.connector.document.jackson.DocumentReferenceModel.CamundaDocumentReferenceModel;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class DocumentContentDecisionTest {

  private static final DocumentContentCapabilities CAPABILITIES =
      DocumentContentCapabilities.defaults();

  private static final AgentDocumentOrigin ORIGIN =
      AgentDocumentOrigin.userMessage(MessageId.of("0190a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a2b"));

  private static AgentDocument agentDocument(@Nullable String contentType, @Nullable Long size) {
    final var reference =
        new CamundaDocumentReferenceModel(
            "store-1",
            "doc-raw-1",
            "hash",
            new CamundaDocumentMetadataModel(
                contentType, null, size, "file.bin", null, null, null));
    return new AgentDocument(AgentDocumentId.of("doc_0123456789ab"), ORIGIN, reference);
  }

  @Test
  void allowsSupportedContentTypeWithinSizeLimit() {
    final var decision = DocumentContentDecision.decide(CAPABILITIES, "application/pdf", 1024L);

    assertThat(decision)
        .isEqualTo(
            new DocumentContentDecision.Allowed(
                DocumentContentKind.PDF, DocumentContentCapabilities.DEFAULT_PDF_MAX_SIZE_BYTES));
  }

  @Test
  void allowsDocumentAtExactSizeLimitBoundary() {
    final long limit = DocumentContentCapabilities.DEFAULT_IMAGE_MAX_SIZE_BYTES;

    final var decision = DocumentContentDecision.decide(CAPABILITIES, "image/png", limit);

    assertThat(decision)
        .isEqualTo(new DocumentContentDecision.Allowed(DocumentContentKind.IMAGE, limit));
  }

  @Test
  void rejectsDocumentOneByteAboveSizeLimit() {
    final long limit = DocumentContentCapabilities.DEFAULT_IMAGE_MAX_SIZE_BYTES;

    final var decision = DocumentContentDecision.decide(CAPABILITIES, "image/png", limit + 1);

    assertThat(decision)
        .isEqualTo(
            new DocumentContentDecision.SizeLimitExceeded(
                DocumentContentKind.IMAGE, "image/png", limit + 1, limit));
  }

  @Test
  void allowsSupportedDocumentWhenMetadataSizeIsAbsent() {
    final var decision = DocumentContentDecision.decide(CAPABILITIES, "text/plain", null);

    assertThat(decision)
        .isEqualTo(
            new DocumentContentDecision.Allowed(
                DocumentContentKind.TEXT, DocumentContentCapabilities.DEFAULT_TEXT_MAX_SIZE_BYTES));
  }

  @Test
  void rejectsUnsupportedContentType() {
    final var decision = DocumentContentDecision.decide(CAPABILITIES, "application/zip", 100L);

    assertThat(decision)
        .isEqualTo(new DocumentContentDecision.UnsupportedContentType("application/zip"));
  }

  @Test
  void rejectsUnsetOrBlankContentTypeWithNullContentType() {
    assertThat(DocumentContentDecision.decide(CAPABILITIES, null, 100L))
        .isEqualTo(new DocumentContentDecision.UnsupportedContentType(null));
    assertThat(DocumentContentDecision.decide(CAPABILITIES, "   ", 100L))
        .isEqualTo(new DocumentContentDecision.UnsupportedContentType(null));
  }

  @Test
  void decidesFromAgentDocumentReferenceMetadataWithoutDownloading() {
    final var tightened = CAPABILITIES.withOperatorLimits(Map.of(DocumentContentKind.TEXT, 500L));

    assertThat(DocumentContentDecision.decide(tightened, agentDocument("text/plain", 500L)))
        .isEqualTo(new DocumentContentDecision.Allowed(DocumentContentKind.TEXT, 500L));
    assertThat(DocumentContentDecision.decide(tightened, agentDocument("text/plain", 501L)))
        .isEqualTo(
            new DocumentContentDecision.SizeLimitExceeded(
                DocumentContentKind.TEXT, "text/plain", 501L, 500L));
    assertThat(DocumentContentDecision.decide(tightened, agentDocument("application/zip", 10L)))
        .isEqualTo(new DocumentContentDecision.UnsupportedContentType("application/zip"));
  }
}
