/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.pagerduty.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.annotation.TemplateDiscriminatorProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty.DefaultValueType;
import io.camunda.connector.generator.java.annotation.TemplateProperty.DropdownPropertyChoice;
import io.camunda.connector.generator.java.annotation.TemplateProperty.Pattern;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyConstraints;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyType;
import io.camunda.connector.generator.java.annotation.TemplateSubType;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.List;

/** The PagerDuty REST API v2 calls the connector makes, one record per operation. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
  @JsonSubTypes.Type(value = PagerDutyOperation.CreateIncident.class, name = "createIncident"),
  @JsonSubTypes.Type(value = PagerDutyOperation.GetIncident.class, name = "getIncident"),
  @JsonSubTypes.Type(value = PagerDutyOperation.ListIncidents.class, name = "listIncidents"),
  @JsonSubTypes.Type(value = PagerDutyOperation.UpdateIncident.class, name = "updateIncident"),
  @JsonSubTypes.Type(value = PagerDutyOperation.AddIncidentNote.class, name = "addIncidentNote"),
  @JsonSubTypes.Type(value = PagerDutyOperation.PostStatusUpdate.class, name = "postStatusUpdate"),
  @JsonSubTypes.Type(
      value = PagerDutyOperation.RequestResponders.class,
      name = "requestResponders"),
  @JsonSubTypes.Type(value = PagerDutyOperation.ListOnCalls.class, name = "listOnCalls")
})
@TemplateDiscriminatorProperty(
    label = "Operation",
    group = "operation",
    name = "type",
    defaultValue = "createIncident",
    description = "The PagerDuty operation to run.")
public sealed interface PagerDutyOperation
    permits PagerDutyOperation.CreateIncident,
        PagerDutyOperation.GetIncident,
        PagerDutyOperation.ListIncidents,
        PagerDutyOperation.UpdateIncident,
        PagerDutyOperation.AddIncidentNote,
        PagerDutyOperation.PostStatusUpdate,
        PagerDutyOperation.RequestResponders,
        PagerDutyOperation.ListOnCalls {

  String ID_PATTERN = "^(=.*|[A-Za-z0-9]+)$";
  String ID_PATTERN_MESSAGE = "Enter a PagerDuty ID: letters and digits only.";
  String EMAIL_PATTERN = "^(=.*|[^\\s@]+@[^\\s@]+)$";
  String EMAIL_PATTERN_MESSAGE = "Enter the email address of a PagerDuty user.";

  String FROM_TOOLTIP =
      "Email address of a PagerDuty user on the account. PagerDuty records the change as made by"
          + " this user.";
  String INCIDENT_ID_TOOLTIP =
      "ID of the incident, such as <code>Q2LMA8KXL3DEQ5</code>, or its number. Create incident and"
          + " List incidents return it as <code>incident.id</code> and <code>incidents[].id</code>.";
  String DATE_TIME = " An ISO 8601 date and time, such as 2026-12-01T09:00:00Z.";
  String LIMIT_TOOLTIP = "Optional number of results per page, up to 100. Defaults to 25.";
  String OFFSET_TOOLTIP =
      "Optional number of results to skip. For the next page, add the limit while the response's"
          + " <code>more</code> is true.";

  /** The {@code From} header, for the operations that PagerDuty requires it for. */
  interface WithFrom {
    String fromEmail();
  }

  /** The operations on one incident. */
  interface OnIncident {
    String incidentId();
  }

  @TemplateSubType(
      id = "createIncident",
      label = "Create incident",
      description = "Open a PagerDuty incident on a service",
      keywords = {"create incident", "open incident", "trigger", "page", "alert", "outage"})
  record CreateIncident(
      @TemplateProperty(
              id = "createIncidentFromEmail",
              group = "operation",
              label = "From",
              tooltip = FROM_TOOLTIP,
              placeholder = "oncall-bot@example.com",
              constraints =
                  @PropertyConstraints(
                      notEmpty = true,
                      pattern = @Pattern(value = EMAIL_PATTERN, message = EMAIL_PATTERN_MESSAGE)))
          @NotBlank
          String fromEmail,
      @TemplateProperty(
              id = "createIncidentServiceId",
              group = "operation",
              label = "Service ID",
              tooltip =
                  "ID of the PagerDuty service the incident is for. It is the last part of the"
                      + " service's URL in PagerDuty.",
              placeholder = "PWIXJZS",
              constraints =
                  @PropertyConstraints(
                      notEmpty = true,
                      pattern = @Pattern(value = ID_PATTERN, message = ID_PATTERN_MESSAGE)))
          @NotBlank
          String serviceId,
      @TemplateProperty(
              id = "createIncidentTitle",
              group = "operation",
              label = "Title",
              tooltip = "A short description of the incident. Responders see it in notifications.",
              placeholder = "Order processing is failing",
              constraints = @PropertyConstraints(notEmpty = true))
          @NotBlank
          String title,
      @TemplateProperty(
              id = "createIncidentUrgency",
              group = "operation",
              label = "Urgency",
              type = PropertyType.Dropdown,
              defaultValue = "default",
              tooltip =
                  "High urgency notifies responders right away. Service default uses the"
                      + " service's urgency rules.",
              choices = {
                @DropdownPropertyChoice(label = "Service default", value = "default"),
                @DropdownPropertyChoice(label = "High", value = "high"),
                @DropdownPropertyChoice(label = "Low", value = "low")
              })
          String urgency,
      @TemplateProperty(
              id = "createIncidentDetails",
              group = "operation",
              label = "Details",
              type = PropertyType.Text,
              optional = true,
              tooltip = "Optional details for responders, shown in the incident's description.")
          String details,
      @TemplateProperty(
              id = "createIncidentKey",
              group = "operation",
              label = "Incident key",
              optional = true,
              placeholder = "order-4711",
              tooltip =
                  "Optional key that identifies the incident. While an incident with the same key"
                      + " is open on the service, PagerDuty rejects a new one, so a retried or"
                      + " repeated request does not open a duplicate.")
          String incidentKey,
      @TemplateProperty(
              id = "createIncidentPriorityId",
              group = "operation",
              label = "Priority ID",
              optional = true,
              placeholder = "P53ZZH5",
              tooltip =
                  "Optional ID of a priority, if the account has priorities enabled. Enter the"
                      + " ID, such as P53ZZH5, not the priority name, such as P1.")
          String priorityId,
      @TemplateProperty(
              id = "createIncidentEscalationPolicyId",
              group = "operation",
              label = "Escalation policy ID",
              optional = true,
              placeholder = "PT20YPA",
              tooltip =
                  "Optional escalation policy to assign instead of the service's. Leave empty"
                      + " when Assignees is set.")
          String escalationPolicyId,
      @TemplateProperty(
              id = "createIncidentAssigneeIds",
              group = "operation",
              label = "Assignees",
              optional = true,
              feel = FeelMode.required,
              placeholder = "[\"PXPGF42\"]",
              tooltip =
                  "Optional user IDs to assign the incident to, as a FEEL list. Leave empty when"
                      + " Escalation policy ID is set.")
          List<String> assigneeIds)
      implements PagerDutyOperation, WithFrom {}

  @TemplateSubType(
      id = "getIncident",
      label = "Get incident",
      description = "Read a PagerDuty incident, for example to branch on its status",
      keywords = {"get incident", "incident status", "read incident"})
  record GetIncident(
      @TemplateProperty(
              id = "getIncidentId",
              group = "operation",
              label = "Incident ID",
              tooltip = INCIDENT_ID_TOOLTIP,
              placeholder = "Q2LMA8KXL3DEQ5",
              constraints =
                  @PropertyConstraints(
                      notEmpty = true,
                      pattern = @Pattern(value = ID_PATTERN, message = ID_PATTERN_MESSAGE)))
          @NotBlank
          String incidentId)
      implements PagerDutyOperation, OnIncident {}

  @TemplateSubType(
      id = "listIncidents",
      label = "List incidents",
      description = "Find PagerDuty incidents by status, service or team",
      keywords = {"list incidents", "find incidents", "open incidents", "search"})
  record ListIncidents(
      @TemplateProperty(
              id = "listIncidentsStatuses",
              group = "operation",
              label = "Statuses",
              optional = true,
              feel = FeelMode.required,
              placeholder = "[\"triggered\", \"acknowledged\"]",
              tooltip =
                  "Optional statuses to return, as a FEEL list of <code>triggered</code>,"
                      + " <code>acknowledged</code> and <code>resolved</code>. Leave empty for"
                      + " all.")
          List<String> statuses,
      @TemplateProperty(
              id = "listIncidentsServiceIds",
              group = "operation",
              label = "Service IDs",
              optional = true,
              feel = FeelMode.required,
              placeholder = "[\"PWIXJZS\"]",
              tooltip = "Optional IDs of the services whose incidents to return, as a FEEL list.")
          List<String> serviceIds,
      @TemplateProperty(
              id = "listIncidentsTeamIds",
              group = "operation",
              label = "Team IDs",
              optional = true,
              feel = FeelMode.required,
              placeholder = "[\"PQ9K7I8\"]",
              tooltip = "Optional IDs of the teams whose incidents to return, as a FEEL list.")
          List<String> teamIds,
      @TemplateProperty(
              id = "listIncidentsKey",
              group = "operation",
              label = "Incident key",
              optional = true,
              tooltip =
                  "Optional incident key, to find the incident that Create incident opened with"
                      + " it.")
          String incidentKey,
      @TemplateProperty(
              id = "listIncidentsDateRange",
              group = "operation",
              label = "Date range",
              type = PropertyType.Dropdown,
              defaultValue = "range",
              tooltip =
                  "PagerDuty returns only the incidents created in the date range, the last month"
                      + " by default. All dates also finds older incidents that are still open.",
              choices = {
                @DropdownPropertyChoice(label = "Since and until", value = "range"),
                @DropdownPropertyChoice(label = "All dates", value = "all")
              })
          String dateRange,
      @TemplateProperty(
              id = "listIncidentsSince",
              group = "operation",
              label = "Since",
              optional = true,
              placeholder = "2026-12-01T09:00:00Z",
              tooltip =
                  "Optional start of the date range, at most 6 months before Until. Defaults to"
                      + " one month before Until. Ignored for All dates."
                      + DATE_TIME)
          String since,
      @TemplateProperty(
              id = "listIncidentsUntil",
              group = "operation",
              label = "Until",
              optional = true,
              placeholder = "2026-12-01T09:00:00Z",
              tooltip =
                  "Optional end of the date range. Defaults to now. Ignored for All dates."
                      + DATE_TIME)
          String until,
      @TemplateProperty(
              id = "listIncidentsLimit",
              group = "operation",
              label = "Limit",
              optional = true,
              placeholder = "25",
              feel = FeelMode.optional,
              tooltip = LIMIT_TOOLTIP)
          @Min(1)
          @Max(100)
          Integer limit,
      @TemplateProperty(
              id = "listIncidentsOffset",
              group = "operation",
              label = "Offset",
              optional = true,
              placeholder = "0",
              feel = FeelMode.optional,
              tooltip = OFFSET_TOOLTIP)
          @Min(0)
          Integer offset)
      implements PagerDutyOperation {

    @JsonIgnore
    public boolean allDates() {
      return "all".equals(dateRange);
    }
  }

  @TemplateSubType(
      id = "updateIncident",
      label = "Update incident",
      description = "Acknowledge, resolve or reassign a PagerDuty incident",
      keywords = {"acknowledge", "resolve", "reassign", "escalate", "update incident"})
  record UpdateIncident(
      @TemplateProperty(
              id = "updateIncidentId",
              group = "operation",
              label = "Incident ID",
              tooltip = INCIDENT_ID_TOOLTIP,
              placeholder = "Q2LMA8KXL3DEQ5",
              constraints =
                  @PropertyConstraints(
                      notEmpty = true,
                      pattern = @Pattern(value = ID_PATTERN, message = ID_PATTERN_MESSAGE)))
          @NotBlank
          String incidentId,
      @TemplateProperty(
              id = "updateIncidentFromEmail",
              group = "operation",
              label = "From",
              tooltip = FROM_TOOLTIP,
              placeholder = "oncall-bot@example.com",
              constraints =
                  @PropertyConstraints(
                      notEmpty = true,
                      pattern = @Pattern(value = EMAIL_PATTERN, message = EMAIL_PATTERN_MESSAGE)))
          @NotBlank
          String fromEmail,
      @TemplateProperty(
              id = "updateIncidentStatus",
              group = "operation",
              label = "Status",
              type = PropertyType.Dropdown,
              defaultValue = "unchanged",
              tooltip =
                  "The new status. Acknowledged stops the escalation and reopens a resolved"
                      + " incident. The service's acknowledgement timeout can return it to"
                      + " Triggered. Resolved closes the incident.",
              choices = {
                @DropdownPropertyChoice(label = "Unchanged", value = "unchanged"),
                @DropdownPropertyChoice(label = "Acknowledged", value = "acknowledged"),
                @DropdownPropertyChoice(label = "Resolved", value = "resolved")
              })
          String status,
      @TemplateProperty(
              id = "updateIncidentResolution",
              group = "operation",
              label = "Resolution",
              type = PropertyType.Text,
              optional = true,
              tooltip =
                  "Optional resolution note, added to the incident's log when it is resolved.")
          String resolution,
      @TemplateProperty(
              id = "updateIncidentAssigneeIds",
              group = "operation",
              label = "Reassign to users",
              optional = true,
              feel = FeelMode.required,
              placeholder = "[\"PXPGF42\"]",
              tooltip =
                  "Optional user IDs to reassign the incident to, as a FEEL list. Leave empty to"
                      + " keep the assignees.")
          List<String> assigneeIds,
      @TemplateProperty(
              id = "updateIncidentEscalationPolicyId",
              group = "operation",
              label = "Reassign to escalation policy",
              optional = true,
              placeholder = "PT20YPA",
              tooltip = "Optional ID of an escalation policy to reassign the incident to.")
          String escalationPolicyId)
      implements PagerDutyOperation, WithFrom, OnIncident {}

  @TemplateSubType(
      id = "addIncidentNote",
      label = "Add incident note",
      description = "Log a process step on a PagerDuty incident's timeline",
      keywords = {"note", "log", "timeline", "comment"})
  record AddIncidentNote(
      @TemplateProperty(
              id = "addIncidentNoteId",
              group = "operation",
              label = "Incident ID",
              tooltip = INCIDENT_ID_TOOLTIP,
              placeholder = "Q2LMA8KXL3DEQ5",
              constraints =
                  @PropertyConstraints(
                      notEmpty = true,
                      pattern = @Pattern(value = ID_PATTERN, message = ID_PATTERN_MESSAGE)))
          @NotBlank
          String incidentId,
      @TemplateProperty(
              id = "addIncidentNoteFromEmail",
              group = "operation",
              label = "From",
              tooltip = FROM_TOOLTIP,
              placeholder = "oncall-bot@example.com",
              constraints =
                  @PropertyConstraints(
                      notEmpty = true,
                      pattern = @Pattern(value = EMAIL_PATTERN, message = EMAIL_PATTERN_MESSAGE)))
          @NotBlank
          String fromEmail,
      @TemplateProperty(
              id = "addIncidentNoteContent",
              group = "operation",
              label = "Note",
              type = PropertyType.Text,
              tooltip = "The note to add to the incident's timeline.",
              constraints = @PropertyConstraints(notEmpty = true))
          @NotBlank
          String note)
      implements PagerDutyOperation, WithFrom, OnIncident {}

  @TemplateSubType(
      id = "postStatusUpdate",
      label = "Post status update",
      description = "Tell the stakeholders of a PagerDuty incident about progress",
      keywords = {"status update", "stakeholders", "notify", "communication"})
  record PostStatusUpdate(
      @TemplateProperty(
              id = "postStatusUpdateIncidentId",
              group = "operation",
              label = "Incident ID",
              tooltip = INCIDENT_ID_TOOLTIP,
              placeholder = "Q2LMA8KXL3DEQ5",
              constraints =
                  @PropertyConstraints(
                      notEmpty = true,
                      pattern = @Pattern(value = ID_PATTERN, message = ID_PATTERN_MESSAGE)))
          @NotBlank
          String incidentId,
      @TemplateProperty(
              id = "postStatusUpdateFromEmail",
              group = "operation",
              label = "From",
              tooltip = FROM_TOOLTIP,
              placeholder = "oncall-bot@example.com",
              constraints =
                  @PropertyConstraints(
                      notEmpty = true,
                      pattern = @Pattern(value = EMAIL_PATTERN, message = EMAIL_PATTERN_MESSAGE)))
          @NotBlank
          String fromEmail,
      @TemplateProperty(
              id = "postStatusUpdateMessage",
              group = "operation",
              label = "Message",
              type = PropertyType.Text,
              tooltip = "The status update for the incident's stakeholders.",
              constraints = @PropertyConstraints(notEmpty = true))
          @NotBlank
          String message,
      @TemplateProperty(
              id = "postStatusUpdateSubject",
              group = "operation",
              label = "Email subject",
              optional = true,
              tooltip =
                  "Optional subject of a custom HTML email. Set it together with HTML message.")
          String subject,
      @TemplateProperty(
              id = "postStatusUpdateHtmlMessage",
              group = "operation",
              label = "HTML message",
              type = PropertyType.Text,
              optional = true,
              tooltip =
                  "Optional HTML body of a custom email to the stakeholders. Set it together with"
                      + " Email subject.")
          String htmlMessage)
      implements PagerDutyOperation, WithFrom, OnIncident {}

  @TemplateSubType(
      id = "requestResponders",
      label = "Request responders",
      description = "Ask more users or escalation policies to join a PagerDuty incident",
      keywords = {"responders", "add responders", "page", "escalate", "help"})
  record RequestResponders(
      @TemplateProperty(
              id = "requestRespondersIncidentId",
              group = "operation",
              label = "Incident ID",
              tooltip = INCIDENT_ID_TOOLTIP,
              placeholder = "Q2LMA8KXL3DEQ5",
              constraints =
                  @PropertyConstraints(
                      notEmpty = true,
                      pattern = @Pattern(value = ID_PATTERN, message = ID_PATTERN_MESSAGE)))
          @NotBlank
          String incidentId,
      @TemplateProperty(
              id = "requestRespondersRequesterId",
              group = "operation",
              label = "Requester ID",
              tooltip =
                  "ID of the PagerDuty user who asks for help. PagerDuty shows the request as"
                      + " theirs.",
              placeholder = "PL1JMK5",
              constraints =
                  @PropertyConstraints(
                      notEmpty = true,
                      pattern = @Pattern(value = ID_PATTERN, message = ID_PATTERN_MESSAGE)))
          @NotBlank
          String requesterId,
      @TemplateProperty(
              id = "requestRespondersMessage",
              group = "operation",
              label = "Message",
              type = PropertyType.Text,
              tooltip = "The message the responders receive, for example where to join.",
              constraints = @PropertyConstraints(notEmpty = true))
          @NotBlank
          String message,
      @TemplateProperty(
              id = "requestRespondersUserIds",
              group = "operation",
              label = "Users",
              optional = true,
              feel = FeelMode.required,
              placeholder = "[\"PJ25ZYX\"]",
              tooltip =
                  "IDs of the users to ask, as a FEEL list. Set this, Escalation policies, or"
                      + " both.")
          List<String> userIds,
      @TemplateProperty(
              id = "requestRespondersEscalationPolicyIds",
              group = "operation",
              label = "Escalation policies",
              optional = true,
              feel = FeelMode.required,
              placeholder = "[\"PT20YPA\"]",
              tooltip =
                  "IDs of the escalation policies to ask, as a FEEL list. Set this, Users, or"
                      + " both.")
          List<String> escalationPolicyIds)
      implements PagerDutyOperation, OnIncident {

    @AssertTrue(message = "Set Users, Escalation policies, or both")
    @JsonIgnore
    public boolean isResponderPresent() {
      return hasId(userIds) || hasId(escalationPolicyIds);
    }

    private static boolean hasId(List<String> ids) {
      return ids != null && ids.stream().anyMatch(id -> id != null && !id.isBlank());
    }
  }

  @TemplateSubType(
      id = "listOnCalls",
      label = "List on-calls",
      description = "Find who is on call for a PagerDuty schedule or escalation policy",
      keywords = {"on-call", "on call", "who is on call", "schedule", "rota"})
  record ListOnCalls(
      @TemplateProperty(
              id = "listOnCallsScheduleIds",
              group = "operation",
              label = "Schedule IDs",
              optional = true,
              feel = FeelMode.required,
              placeholder = "[\"PI7DH85\"]",
              tooltip =
                  "Optional IDs of the schedules whose on-calls to return, as a FEEL list. Add"
                      + " <code>null</code> to also return on-calls that escalation rules target"
                      + " directly, outside any schedule.")
          List<String> scheduleIds,
      @TemplateProperty(
              id = "listOnCallsEscalationPolicyIds",
              group = "operation",
              label = "Escalation policy IDs",
              optional = true,
              feel = FeelMode.required,
              placeholder = "[\"PT20YPA\"]",
              tooltip =
                  "Optional IDs of the escalation policies whose on-calls to return, as a FEEL"
                      + " list.")
          List<String> escalationPolicyIds,
      @TemplateProperty(
              id = "listOnCallsUserIds",
              group = "operation",
              label = "User IDs",
              optional = true,
              feel = FeelMode.required,
              placeholder = "[\"PXPGF42\"]",
              tooltip = "Optional IDs of the users whose on-calls to return, as a FEEL list.")
          List<String> userIds,
      @TemplateProperty(
              id = "listOnCallsSince",
              group = "operation",
              label = "Since",
              optional = true,
              placeholder = "2026-12-01T09:00:00Z",
              tooltip =
                  "Optional start of the time range. Defaults to now: leave Since and Until empty"
                      + " to find who is on call now. For a time in the future, also set Until."
                      + DATE_TIME)
          String since,
      @TemplateProperty(
              id = "listOnCallsUntil",
              group = "operation",
              label = "Until",
              optional = true,
              placeholder = "2026-12-01T09:00:00Z",
              tooltip =
                  "Optional end of the time range. Defaults to now, so set it whenever Since is in"
                      + " the future: PagerDuty rejects an Until before Since."
                      + DATE_TIME)
          String until,
      @TemplateProperty(
              id = "listOnCallsEarliest",
              group = "operation",
              label = "Earliest only",
              defaultValue = "false",
              defaultValueType = DefaultValueType.Boolean,
              tooltip =
                  "Returns only the earliest on-call of each user for each escalation policy and"
                      + " level in the time range.")
          boolean earliest,
      @TemplateProperty(
              id = "listOnCallsLimit",
              group = "operation",
              label = "Limit",
              optional = true,
              placeholder = "25",
              feel = FeelMode.optional,
              tooltip = LIMIT_TOOLTIP)
          @Min(1)
          @Max(100)
          Integer limit,
      @TemplateProperty(
              id = "listOnCallsOffset",
              group = "operation",
              label = "Offset",
              optional = true,
              placeholder = "0",
              feel = FeelMode.optional,
              tooltip = OFFSET_TOOLTIP)
          @Min(0)
          Integer offset)
      implements PagerDutyOperation {}
}
