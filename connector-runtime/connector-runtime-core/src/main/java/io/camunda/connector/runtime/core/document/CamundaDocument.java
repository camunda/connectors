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
package io.camunda.connector.runtime.core.document;

import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentLinkParameters;
import io.camunda.connector.api.document.DocumentMetadata;
import io.camunda.connector.api.document.DocumentReference;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.runtime.core.document.store.CamundaDocumentStore;
import java.io.InputStream;
import java.util.Base64;

public class CamundaDocument implements Document {

  private final DocumentMetadata metadata;
  private final CamundaDocumentReference reference;
  private final CamundaDocumentStore documentStore;

  public CamundaDocument(
      DocumentMetadata metadata,
      CamundaDocumentReference reference,
      CamundaDocumentStore documentStore) {
    this.metadata = metadata;
    this.reference = reference;
    this.documentStore = documentStore;
  }

  @Override
  public DocumentMetadata metadata() {
    return metadata;
  }

  @Override
  public String asBase64() {
    return Base64.getEncoder().encodeToString(asByteArray());
  }

  @Override
  public InputStream asInputStream() {
    return documentStore.getDocumentContent(reference);
  }

  @Override
  public byte[] asByteArray() {
    try (InputStream content = documentStore.getDocumentContent(reference)) {
      return content.readAllBytes();
    } catch (Exception e) {
      throw new RuntimeException("Failed to read document content: " + e.getMessage(), e);
    }
  }

  @Override
  public DocumentReference reference() {
    return reference;
  }

  @Override
  public String generateLink(DocumentLinkParameters parameters) {
    return documentStore.generateLink(reference, parameters);
  }
<<<<<<< HEAD
=======

  public void delete() {
    documentStore.deleteDocument(reference);
  }

  /**
   * Identifies the document in logs and failure messages without reading its content or exposing
   * its file name, which is user-provided.
   */
  @Override
  public String toString() {
    return "CamundaDocument{documentId="
        + reference.getDocumentId()
        + ", storeId="
        + reference.getStoreId()
        + ", contentType="
        + (metadata == null ? null : mediaType(metadata.getContentType()))
        + ", size="
        + (metadata == null ? null : metadata.getSize())
        + "}";
  }

  /** Drops parameters such as {@code name=...}, which can carry a file name. */
  private static String mediaType(String contentType) {
    if (contentType == null) {
      return null;
    }
    final int parameters = contentType.indexOf(';');
    return (parameters < 0 ? contentType : contentType.substring(0, parameters)).trim();
  }
>>>>>>> c71a7fb7 (fix(runtime): report why an intrinsic function failed (#11046))
}
