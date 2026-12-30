"""Fails when a `uses:` line references an external action that is not pinned to a commit SHA.

Pass file paths, or `-` to read text from stdin.
"""
import re
import sys
from pathlib import Path

FULL_SHA = re.compile(r"@[0-9a-f]{40}$")


def unpinned(text):
    """Returns (line number, reference) for each external action without a full SHA pin."""
    found = []
    for number, line in enumerate(text.splitlines(), start=1):
        code = line.split("#")[0].strip().removeprefix("-").strip()
        if not code.startswith("uses:"):
            continue
        ref = code.removeprefix("uses:").strip().strip("'\"")
        is_local_or_docker = ref.startswith(("./", "docker://"))
        if not is_local_or_docker and not FULL_SHA.search(ref):
            found.append((number, ref))
    return found


def main(paths):
    failed = False
    for path in paths:
        text = sys.stdin.read() if path == "-" else Path(path).read_text(encoding="utf-8")
        for number, ref in unpinned(text):
            print(f"{path}:{number}: {ref} is not pinned to a full commit SHA")
            failed = True
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
