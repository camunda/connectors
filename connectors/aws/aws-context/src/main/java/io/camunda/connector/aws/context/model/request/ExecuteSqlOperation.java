/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.request;

import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateSubType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

@TemplateSubType(
    id = "executeSql",
    label = "Run SQL query",
    description =
        "Run a read-only SQL query over Glue Data Catalog tables connected to an AWS Context agent context",
    keywords = {"sql", "query data", "glue", "athena", "read data"})
public record ExecuteSqlOperation(
    @NotBlank
        @TemplateProperty(
            id = "executeSql.connectionId",
            group = "executeSql",
            label = "Connection ID",
            tooltip =
                "ID of the Glue Data Catalog connection linked to the agent context that holds the tables.")
        String connectionId,
    @NotBlank
        @TemplateProperty(
            id = "executeSql.statement",
            group = "executeSql",
            label = "SQL statement",
            tooltip =
                "One read-only SELECT or WITH statement, without a trailing semicolon. Double-quote every identifier, because unquoted names are upper-cased, and name each table by its quoted Glue table ARN. AWS Context returns at most 50,000 rows and refuses results over 5 MiB.",
            type = TemplateProperty.PropertyType.Text,
            placeholder =
                "SELECT \"loan_id\", \"exposure\", \"default_probability\" FROM \"arn:aws:glue:us-east-1:123456789012:table/lending/loans\" LIMIT 100")
        String statement,
    @NotEmpty
        @Size(max = 10)
        @TemplateProperty(
            id = "executeSql.tableArns",
            group = "executeSql",
            label = "Glue table ARNs",
            tooltip =
                "Fully qualified ARNs of every Glue table the statement reads, up to 10. AWS Context only resolves the tables listed here.",
            placeholder = "[\"arn:aws:glue:us-east-1:123456789012:table/lending/loans\"]",
            feel = FeelMode.required)
        List<
                @Pattern(
                    regexp = "arn:aws[a-z-]*:glue:[a-z0-9-]+:\\d{12}:table/\\S+",
                    message =
                        "must be a fully qualified Glue table ARN, such as arn:aws:glue:<region>:<account>:table/<database>/<table>")
                String>
            tableArns)
    implements AwsContextOperation {}
