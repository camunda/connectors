/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.managedscript;

import static io.camunda.connector.managedscript.api.CloudProviderFactory.DEFAULT_LOG_RETENTION_DAYS;
import static io.camunda.connector.managedscript.api.CloudProviderFactory.DEFAULT_MAX_INSTANCE_COUNT;
import static io.camunda.connector.managedscript.api.CloudProviderFactory.DEFAULT_MEMORY_MB;
import static java.util.Objects.requireNonNullElse;

import io.camunda.connector.api.annotation.Configuration;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty.DropdownPropertyChoice;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyCondition;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyConstraints;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyType;

@Configuration(
    id = "io.camunda:managed-script-environment:1",
    name = "Managed script execution environment")
public record ExecutionConfiguration(
    @TemplateProperty(
            group = "execution",
            id = "cloudAuthentication",
            label = "Authentication",
            type = PropertyType.Dropdown,
            defaultValue = "awsKeys",
            choices = {
              @DropdownPropertyChoice(value = "awsKeys", label = "AWS Lambda - Access keys"),
              @DropdownPropertyChoice(
                  value = "awsDefault",
                  label = "AWS Lambda - Default credentials (Self-Managed or hybrid)"),
              @DropdownPropertyChoice(
                  value = "gcpKey",
                  label = "Google Cloud Run - Service account key"),
              @DropdownPropertyChoice(
                  value = "gcpDefault",
                  label =
                      "Google Cloud Run - Application Default Credentials (Self-Managed or hybrid)")
            })
        String authentication,
    @TemplateProperty(
            group = "execution",
            label = "Region",
            constraints = @PropertyConstraints(notEmpty = true))
        String region,
    @TemplateProperty(
            group = "execution",
            label = "Deployment prefix",
            tooltip = "Use a unique prefix per cluster, authorized by the deployment permissions.",
            constraints = @PropertyConstraints(notEmpty = true, maxLength = 35))
        String deploymentNamePrefix,
    @TemplateProperty(
            group = "execution",
            label = "Access key ID",
            secret = true,
            condition = @PropertyCondition(property = "cloudAuthentication", equals = "awsKeys"),
            constraints = @PropertyConstraints(notEmpty = true))
        String accessKeyId,
    @TemplateProperty(
            group = "execution",
            label = "Secret access key",
            secret = true,
            condition = @PropertyCondition(property = "cloudAuthentication", equals = "awsKeys"),
            constraints = @PropertyConstraints(notEmpty = true))
        String secretAccessKey,
    @TemplateProperty(
            group = "execution",
            label = "Execution role ARN",
            condition =
                @PropertyCondition(
                    property = "cloudAuthentication",
                    oneOf = {"awsKeys", "awsDefault"}),
            constraints = @PropertyConstraints(notEmpty = true))
        String executionRoleArn,
    @TemplateProperty(
            group = "execution",
            label = "Project ID",
            condition =
                @PropertyCondition(
                    property = "cloudAuthentication",
                    oneOf = {"gcpKey", "gcpDefault"}),
            constraints = @PropertyConstraints(notEmpty = true))
        String projectId,
    @TemplateProperty(
            group = "execution",
            label = "Service account JSON key",
            secret = true,
            condition = @PropertyCondition(property = "cloudAuthentication", equals = "gcpKey"),
            constraints = @PropertyConstraints(notEmpty = true))
        String serviceAccountKey,
    @TemplateProperty(
            group = "execution",
            label = "Function service account",
            condition =
                @PropertyCondition(
                    property = "cloudAuthentication",
                    oneOf = {"gcpKey", "gcpDefault"}),
            constraints = @PropertyConstraints(notEmpty = true))
        String functionServiceAccount,
    @TemplateProperty(
            group = "execution",
            label = "Build service account",
            condition =
                @PropertyCondition(
                    property = "cloudAuthentication",
                    oneOf = {"gcpKey", "gcpDefault"}),
            constraints = @PropertyConstraints(notEmpty = true))
        String buildServiceAccount,
    @TemplateProperty(
            group = "execution",
            label = "Deployer service account",
            optional = true,
            tooltip =
                "Service account to impersonate if the default credentials cannot mint ID tokens.",
            condition = @PropertyCondition(property = "cloudAuthentication", equals = "gcpDefault"))
        String deployerServiceAccount,
    @TemplateProperty(
            group = "execution",
            label = "Memory (MB)",
            optional = true,
            placeholder = "512")
        Integer memoryMb,
    @TemplateProperty(
            group = "execution",
            label = "Log retention (days)",
            optional = true,
            placeholder = "30",
            condition =
                @PropertyCondition(
                    property = "cloudAuthentication",
                    oneOf = {"awsKeys", "awsDefault"}))
        Integer logRetentionDays,
    @TemplateProperty(
            group = "execution",
            label = "Reserved concurrency",
            optional = true,
            condition =
                @PropertyCondition(
                    property = "cloudAuthentication",
                    oneOf = {"awsKeys", "awsDefault"}))
        Integer reservedConcurrency,
    @TemplateProperty(
            group = "execution",
            label = "Maximum instances",
            optional = true,
            placeholder = "1000",
            condition =
                @PropertyCondition(
                    property = "cloudAuthentication",
                    oneOf = {"gcpKey", "gcpDefault"}))
        Integer maxInstanceCount) {

  // Client and deployment keys must describe the effective settings, not hidden Modeler fields.
  public ExecutionConfiguration {
    boolean aws = "awsKeys".equals(authentication) || "awsDefault".equals(authentication);
    memoryMb = requireNonNullElse(memoryMb, DEFAULT_MEMORY_MB);
    if (!"awsKeys".equals(authentication)) {
      accessKeyId = null;
      secretAccessKey = null;
    }
    executionRoleArn = aws ? normalized(executionRoleArn) : null;
    logRetentionDays =
        aws ? requireNonNullElse(logRetentionDays, DEFAULT_LOG_RETENTION_DAYS) : null;
    reservedConcurrency = aws ? reservedConcurrency : null;
    projectId = aws ? null : normalized(projectId);
    functionServiceAccount = aws ? null : normalized(functionServiceAccount);
    buildServiceAccount = aws ? null : normalized(buildServiceAccount);
    deployerServiceAccount =
        "gcpDefault".equals(authentication) ? normalized(deployerServiceAccount) : null;
    serviceAccountKey = "gcpKey".equals(authentication) ? serviceAccountKey : null;
    maxInstanceCount =
        aws ? null : requireNonNullElse(maxInstanceCount, DEFAULT_MAX_INSTANCE_COUNT);
  }

  private static String normalized(String value) {
    return value == null || value.isBlank() ? null : value.strip();
  }

  String provider(boolean saas) {
    require(authentication, "authentication");
    if (region == null || !region.matches("[a-z][a-z0-9-]{0,62}")) {
      throw new ConnectorException(
          "INVALID_JOB", "Provide a valid cloud region in the execution environment");
    }
    require(deploymentNamePrefix, "deployment prefix");
    if (!deploymentNamePrefix.matches("[a-z][a-z0-9-]{0,34}")) {
      throw new ConnectorException(
          "INVALID_JOB",
          "Deployment prefix must start with a lowercase letter and contain at most 35 lowercase letters, digits or hyphens");
    }
    if (saas && ("awsDefault".equals(authentication) || "gcpDefault".equals(authentication))) {
      throw new ConnectorException(
          "INVALID_JOB", "Default cloud credentials are not available on Camunda SaaS");
    }
    return switch (authentication) {
      case "awsKeys", "awsDefault" -> {
        if ("awsKeys".equals(authentication)) {
          require(accessKeyId, "access key ID");
          require(secretAccessKey, "secret access key");
        }
        require(executionRoleArn, "execution role ARN");
        yield "aws";
      }
      case "gcpKey", "gcpDefault" -> {
        if ("gcpKey".equals(authentication)) {
          require(serviceAccountKey, "service account JSON key");
        }
        require(projectId, "project ID");
        require(functionServiceAccount, "function service account");
        require(buildServiceAccount, "build service account");
        yield "gcp";
      }
      default ->
          throw new ConnectorException("INVALID_JOB", "Unsupported managed script authentication");
    };
  }

  private static void require(String value, String field) {
    if (value == null || value.isBlank()) {
      throw new ConnectorException(
          "INVALID_JOB", "Missing " + field + " in the managed script execution environment");
    }
  }

  @Override
  public String toString() {
    return "ExecutionConfiguration[redacted]";
  }
}
