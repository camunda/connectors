import unittest

from check_pinned_actions import unpinned

SHA = "a" * 40


class UnpinnedTest(unittest.TestCase):
    def test_sha_pin_passes(self):
        self.assertEqual(unpinned(f"- uses: actions/checkout@{SHA} # v7"), [])

    def test_tag_fails(self):
        self.assertEqual(unpinned("- uses: actions/checkout@v4"), [(1, "actions/checkout@v4")])

    def test_branch_fails(self):
        self.assertEqual(unpinned("  uses: org/repo/.github/workflows/x.yml@main"),
                         [(1, "org/repo/.github/workflows/x.yml@main")])

    def test_short_sha_fails(self):
        self.assertEqual(len(unpinned("- uses: actions/checkout@3d3c42e")), 1)

    def test_local_and_docker_pass(self):
        self.assertEqual(unpinned("- uses: ./.github/actions/foo\n- uses: docker://alpine:3"), [])

    def test_extra_spaces_after_the_dash_are_checked(self):
        self.assertEqual(unpinned("-   uses: actions/checkout@v4"), [(1, "actions/checkout@v4")])

    def test_quoted_reference_is_checked(self):
        self.assertEqual(len(unpinned("- uses: 'actions/checkout@v4'")), 1)

    def test_reports_line_numbers(self):
        text = f"steps:\n  - uses: a/b@{SHA}\n  - uses: c/d@v1\n"
        self.assertEqual(unpinned(text), [(3, "c/d@v1")])


if __name__ == "__main__":
    unittest.main()
