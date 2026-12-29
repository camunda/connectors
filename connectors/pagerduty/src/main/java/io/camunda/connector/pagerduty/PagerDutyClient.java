/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.pagerduty;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.error.ConnectorRetryException;
import io.camunda.connector.http.client.client.HttpClient;
import io.camunda.connector.http.client.mapper.ResponseMappers;
import io.camunda.connector.http.client.model.HttpClientRequest;
import io.camunda.connector.http.client.model.HttpMethod;
import io.camunda.connector.pagerduty.model.PagerDutyOperation;
import io.camunda.connector.pagerduty.model.PagerDutyOperation.AddIncidentNote;
import io.camunda.connector.pagerduty.model.PagerDutyOperation.CreateIncident;
import io.camunda.connector.pagerduty.model.PagerDutyOperation.GetIncident;
import io.camunda.connector.pagerduty.model.PagerDutyOperation.ListIncidents;
import io.camunda.connector.pagerduty.model.PagerDutyOperation.ListOnCalls;
import io.camunda.connector.pagerduty.model.PagerDutyOperation.OnIncident;
import io.camunda.connector.pagerduty.model.PagerDutyOperation.PostStatusUpdate;
import io.camunda.connector.pagerduty.model.PagerDutyOperation.RequestResponders;
import io.camunda.connector.pagerduty.model.PagerDutyOperation.UpdateIncident;
import io.camunda.connector.pagerduty.model.PagerDutyOperation.WithFrom;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Makes one PagerDuty REST API v2 call per operation through the connector SDK's {@link
 * HttpClient}, so the connector shares its transport: timeouts, proxy support, TLS and the URL
 * blocklist.
 *
 * <p>The connector builds the whole URL itself and sends it as it is: PagerDuty repeats a list
 * filter once per value, such as {@code statuses[]=triggered&statuses[]=acknowledged}, which the
 * client's query parameter map cannot hold. Every value is percent-encoded here, IDs in the path
 * included, so a value cannot reach another path or parameter.
 */
class PagerDutyClient {

  static final String ACCEPT = "application/vnd.pagerduty+json;version=2";
  static final String CONTENT_TYPE = "application/json";

  private final HttpClient httpClient;
  private final ObjectMapper objectMapper;

  PagerDutyClient(HttpClient httpClient, ObjectMapper objectMapper) {
    this.httpClient = httpClient;
    this.objectMapper = objectMapper;
  }

  /**
   * Runs the operation and returns PagerDuty's JSON response, such as {@code {incident: {...}}}.
   */
  Object execute(String baseUrl, String apiKey, PagerDutyOperation operation) {
    Call call = toCall(operation);

    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("Authorization", "Token token=" + apiKey);
    headers.put("Accept", ACCEPT);
    if (operation instanceof WithFrom withFrom) {
      headers.put("From", withFrom.fromEmail().strip());
    }

    HttpClientRequest request = new HttpClientRequest();
    request.setMethod(call.method());
    request.setUrl(stripTrailingSlash(baseUrl) + call.path() + query(call.query()));
    // The URL is already encoded, see query() and segment().
    request.setSkipEncoding("true");
    // The HTTP client would otherwise repeat any request once after a 429 or 503.
    request.setAutomaticRetriesDisabled(!isRetrySafe(operation));
    if (call.body() != null) {
      headers.put("Content-Type", CONTENT_TYPE);
      request.setBody(serialize(call.body()));
    }
    request.setHeaders(headers);

    String response;
    try {
      response = httpClient.execute(request, ResponseMappers.asString()).entity();
    } catch (ConnectorException e) {
      if (!isRetrySafe(operation) && PagerDutyErrors.mayHaveBeenApplied(e)) {
        throw PagerDutyErrors.notRetried(e);
      }
      throw PagerDutyErrors.from(e);
    }
    return parse(response);
  }

  /**
   * Whether repeating the operation after a lost response is safe. Reads and updates are. Create
   * incident is with an incident key: PagerDuty rejects a second open incident with the same key.
   * Notes, status updates and responder requests would be posted twice. Any other operation is
   * treated as unsafe.
   */
  static boolean isRetrySafe(PagerDutyOperation operation) {
    if (operation instanceof CreateIncident create) {
      return blankToNull(create.incidentKey()) != null;
    }
    return operation instanceof GetIncident
        || operation instanceof ListIncidents
        || operation instanceof UpdateIncident
        || operation instanceof ListOnCalls;
  }

  static Call toCall(PagerDutyOperation operation) {
    return switch (operation) {
      case CreateIncident op -> Call.post("/incidents", Map.of("incident", createIncidentBody(op)));
      case GetIncident op -> Call.get(incidentPath(op), List.of());
      case ListIncidents op -> Call.get("/incidents", listIncidentsQuery(op));
      case UpdateIncident op -> Call.put(incidentPath(op), Map.of("incident", updateBody(op)));
      case AddIncidentNote op ->
          Call.post(incidentPath(op) + "/notes", Map.of("note", Map.of("content", op.note())));
      case PostStatusUpdate op ->
          Call.post(incidentPath(op) + "/status_updates", statusUpdateBody(op));
      case RequestResponders op ->
          Call.post(incidentPath(op) + "/responder_requests", responderRequestBody(op));
      case ListOnCalls op -> Call.get("/oncalls", listOnCallsQuery(op));
    };
  }

  private static Map<String, Object> createIncidentBody(CreateIncident op) {
    Map<String, Object> incident = new LinkedHashMap<>();
    put(incident, "type", "incident");
    put(incident, "title", op.title());
    put(incident, "service", reference(op.serviceId(), "service_reference"));
    put(incident, "urgency", "default".equals(op.urgency()) ? null : blankToNull(op.urgency()));
    String details = blankToNull(op.details());
    if (details != null) {
      put(incident, "body", Map.of("type", "incident_body", "details", details));
    }
    put(incident, "incident_key", blankToNull(op.incidentKey()));
    put(incident, "priority", reference(op.priorityId(), "priority_reference"));
    put(
        incident,
        "escalation_policy",
        reference(op.escalationPolicyId(), "escalation_policy_reference"));
    put(incident, "assignments", assignments(op.assigneeIds()));
    return incident;
  }

  private static Map<String, Object> updateBody(UpdateIncident op) {
    Map<String, Object> incident = new LinkedHashMap<>();
    put(incident, "type", "incident_reference");
    put(incident, "status", "unchanged".equals(op.status()) ? null : blankToNull(op.status()));
    put(incident, "resolution", blankToNull(op.resolution()));
    put(
        incident,
        "escalation_policy",
        reference(op.escalationPolicyId(), "escalation_policy_reference"));
    put(incident, "assignments", assignments(op.assigneeIds()));
    return incident;
  }

  private static Map<String, Object> statusUpdateBody(PostStatusUpdate op) {
    Map<String, Object> body = new LinkedHashMap<>();
    put(body, "message", op.message());
    put(body, "subject", blankToNull(op.subject()));
    put(body, "html_message", blankToNull(op.htmlMessage()));
    return body;
  }

  private static Map<String, Object> responderRequestBody(RequestResponders op) {
    List<Map<String, String>> targets = new ArrayList<>();
    targets.addAll(targets(op.userIds(), "user_reference"));
    targets.addAll(targets(op.escalationPolicyIds(), "escalation_policy_reference"));
    Map<String, Object> body = new LinkedHashMap<>();
    put(body, "requester_id", op.requesterId().strip());
    put(body, "message", op.message());
    put(
        body,
        "responder_request_targets",
        targets.stream()
            .map(target -> Map.<String, Object>of("responder_request_target", target))
            .toList());
    return body;
  }

  private static List<Map.Entry<String, String>> listIncidentsQuery(ListIncidents op) {
    List<Map.Entry<String, String>> query = new ArrayList<>();
    addAll(query, "statuses[]", op.statuses());
    addAll(query, "service_ids[]", op.serviceIds());
    addAll(query, "team_ids[]", op.teamIds());
    add(query, "incident_key", op.incidentKey());
    if (op.allDates()) {
      add(query, "date_range", "all");
    } else {
      add(query, "since", op.since());
      add(query, "until", op.until());
    }
    add(query, "limit", op.limit());
    add(query, "offset", op.offset());
    return query;
  }

  private static List<Map.Entry<String, String>> listOnCallsQuery(ListOnCalls op) {
    List<Map.Entry<String, String>> query = new ArrayList<>();
    addAll(query, "schedule_ids[]", op.scheduleIds());
    addAll(query, "escalation_policy_ids[]", op.escalationPolicyIds());
    addAll(query, "user_ids[]", op.userIds());
    add(query, "since", op.since());
    add(query, "until", op.until());
    if (op.earliest()) {
      add(query, "earliest", "true");
    }
    add(query, "limit", op.limit());
    add(query, "offset", op.offset());
    return query;
  }

  /**
   * Adds the parameter once per value. A null value is sent empty, such as {@code schedule_ids[]=}:
   * PagerDuty reads that as null, which for List on-calls adds the on-calls of escalation rules
   * that target users directly.
   */
  private static void addAll(
      List<Map.Entry<String, String>> query, String name, List<String> values) {
    if (values != null) {
      for (String value : values) {
        query.add(Map.entry(name, value == null ? "" : value.strip()));
      }
    }
  }

  private static void add(List<Map.Entry<String, String>> query, String name, Object value) {
    if (value != null && !String.valueOf(value).isBlank()) {
      query.add(Map.entry(name, String.valueOf(value).strip()));
    }
  }

  static String query(List<Map.Entry<String, String>> parameters) {
    if (parameters.isEmpty()) {
      return "";
    }
    return parameters.stream()
        .map(p -> encode(p.getKey()) + "=" + encode(p.getValue()))
        .collect(Collectors.joining("&", "?", ""));
  }

  private static String incidentPath(OnIncident op) {
    return "/incidents/" + segment(op.incidentId());
  }

  /**
   * Percent-encodes a path segment, the dot included, so an ID cannot end the segment, climb out of
   * it with {@code ..}, or start the query or fragment.
   */
  static String segment(String value) {
    return encode(value.strip()).replace(".", "%2E");
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
  }

  private static Map<String, String> reference(String id, String type) {
    String value = blankToNull(id);
    return value == null ? null : Map.of("id", value, "type", type);
  }

  private static List<Map<String, Object>> assignments(List<String> userIds) {
    List<Map<String, Object>> assignments =
        targets(userIds, "user_reference").stream()
            .map(target -> Map.<String, Object>of("assignee", target))
            .toList();
    return assignments.isEmpty() ? null : assignments;
  }

  private static List<Map<String, String>> targets(List<String> ids, String type) {
    if (ids == null) {
      return List.of();
    }
    return ids.stream()
        .map(PagerDutyClient::blankToNull)
        .filter(id -> id != null)
        .map(id -> Map.of("id", id, "type", type))
        .toList();
  }

  /** Leaves out empty values instead of sending them as null. */
  private static void put(Map<String, Object> map, String key, Object value) {
    if (value != null) {
      map.put(key, value);
    }
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.strip();
  }

  private static String stripTrailingSlash(String url) {
    return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
  }

  private String serialize(Object body) {
    try {
      return objectMapper.writeValueAsString(body);
    } catch (JsonProcessingException e) {
      throw new ConnectorException("Failed to serialize the PagerDuty request body", e);
    }
  }

  private Object parse(String response) {
    if (response == null || response.isBlank()) {
      return null;
    }
    try {
      return objectMapper.readValue(response, Object.class);
    } catch (JsonProcessingException e) {
      throw ConnectorRetryException.builder()
          .errorCode("INVALID_RESPONSE")
          .message("PagerDuty returned a response that is not JSON")
          .retries(0)
          .cause(e)
          .build();
    }
  }

  /** The HTTP method, path, query parameters and JSON body of one PagerDuty call. */
  record Call(HttpMethod method, String path, List<Map.Entry<String, String>> query, Object body) {

    static Call get(String path, List<Map.Entry<String, String>> query) {
      return new Call(HttpMethod.GET, path, query, null);
    }

    static Call post(String path, Object body) {
      return new Call(HttpMethod.POST, path, List.of(), body);
    }

    static Call put(String path, Object body) {
      return new Call(HttpMethod.PUT, path, List.of(), body);
    }
  }
}
