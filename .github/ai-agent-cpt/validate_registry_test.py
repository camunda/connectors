#!/usr/bin/env python3

import json
import pathlib
import unittest

import validate_registry


REGISTRY_PATH = (
    pathlib.Path(__file__).parents[2]
    / "connectors-e2e-test"
    / "connectors-e2e-test-agentic-ai"
    / "connectors-e2e-test-agentic-ai-real-llm"
    / "src"
    / "test"
    / "resources"
    / "ai-agent-cpt"
    / "registry.json"
)


class ValidateRegistryTest(unittest.TestCase):

    def setUp(self):
        self.registry = json.loads(REGISTRY_PATH.read_text(encoding="utf-8"))

    def validate(self):
        validate_registry.validate(self.registry, self.registry["rows"])

    def test_current_registry_is_valid(self):
        self.validate()

    def test_renders_group_array_as_maven_tag_expression(self):
        matrix = validate_registry.render_ci_matrix(self.registry["rows"])
        row = next(row for row in matrix if row["name"] == "OpenAI native capability CPT")

        self.assertEqual("openai-native", row["id"])
        self.assertEqual(
            "core-smoke | structured-output | reasoning",
            row["groups"],
        )

    def test_bedrock_document_row_selects_only_tool_result_tests(self):
        matrix = validate_registry.render_ci_matrix(self.registry["rows"])
        row = next(row for row in matrix if row["id"] == "bedrock-document-tools")

        self.assertEqual("bedrock", row["provider-group"])
        self.assertEqual("document-tool-results", row["groups"])
        self.assertEqual(
            ["bedrock-provider", "bedrock-documents"], row["credential-profiles"]
        )

    def test_rejects_empty_ci_matrix(self):
        for row in self.registry["rows"]:
            row["ci"] = False

        with self.assertRaisesRegex(ValueError, "at least one ci=true row"):
            self.validate()

    def test_temporary_skips_preserve_working_provider_rows(self):
        for row in self.registry["rows"]:
            row.pop("skipReason", None)
            if row["id"] in {"bundle-e2e", "vertex-native", "bedrock-documents"}:
                row["skipReason"] = "Restoring provider credentials and model access"
        self.validate()
        matrix = validate_registry.render_ci_matrix(self.registry["rows"])

        self.assertEqual(
            [
                "openai-native",
                "bedrock-native",
                "bedrock-document-tools",
                "openai-documents",
            ],
            [row["id"] for row in matrix],
        )

        for row in self.registry["rows"]:
            row.pop("skipReason", None)
        self.validate()
        restored = validate_registry.render_ci_matrix(self.registry["rows"])
        self.assertEqual(
            [
                "bundle-e2e",
                "openai-native",
                "vertex-native",
                "bedrock-native",
                "bedrock-document-tools",
                "openai-documents",
                "bedrock-documents",
            ],
            [row["id"] for row in restored],
        )

    def test_rejects_invalid_skip_reason(self):
        row = next(row for row in self.registry["rows"] if row["id"] == "vertex-native")
        for reason in ("", " ", True, None, 1):
            with self.subTest(reason=reason):
                row["skipReason"] = reason
                with self.assertRaisesRegex(
                    ValueError, "skipReason must be a non-empty string"
                ):
                    self.validate()

    def test_rejects_native_ci_row_without_provider_group(self):
        row = next(row for row in self.registry["rows"] if row["id"] == "openai-native")
        row["providerGroup"] = ""

        with self.assertRaisesRegex(ValueError, "native ci rows require a providerGroup"):
            self.validate()

    def test_rejects_missing_required_ci_capability(self):
        row = next(row for row in self.registry["rows"] if row["id"] == "vertex-native")
        row["groups"].remove("reasoning")

        with self.assertRaisesRegex(ValueError, "reasoning"):
            self.validate()

    def test_rejects_duplicate_group(self):
        row = next(row for row in self.registry["rows"] if row["id"] == "openai-native")
        row["groups"].append("reasoning")

        with self.assertRaisesRegex(ValueError, "unique non-empty strings"):
            self.validate()

    def test_rejects_missing_required_provider_group(self):
        del self.registry["requiredCiCapabilities"]["bedrock"]

        with self.assertRaisesRegex(ValueError, "define exactly these provider groups"):
            self.validate()

    def test_rejects_invalid_row_identity_and_build_inputs(self):
        row = next(row for row in self.registry["rows"] if row["id"] == "openai-native")
        invalid = [
            ("id", "OpenAI/native", "id must contain only"),
            ("name", "", "name must be non-empty"),
            ("mavenProjects", "", "mavenProjects must be non-empty"),
            (
                "credentialProfiles",
                ["openai", "openai"],
                "unique non-empty strings",
            ),
            ("credentialProfiles", [""], "unique non-empty strings"),
        ]
        for field, value, message in invalid:
            with self.subTest(field=field, value=value):
                original = row[field]
                row[field] = value
                try:
                    with self.assertRaisesRegex(ValueError, message):
                        self.validate()
                finally:
                    row[field] = original


if __name__ == "__main__":
    unittest.main()
