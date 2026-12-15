"""Fails when a workflow or action file uses an external action that is not pinned to a commit SHA.

Pass file paths, or `-` to read text from stdin."""
import re
import sys

USES = re.compile(r"^\s*(?:-\s+)?uses:\s*['\"]?([^\s'\"#]+)")
SHA = re.compile(r"@[0-9a-f]{40}$")


def unpinned(text):
    """Returns (line number, reference) for each `uses:` that is neither local, a docker image, nor a SHA pin."""
    found = []
    for number, line in enumerate(text.splitlines(), start=1):
        match = USES.match(line)
        if not match:
            continue
        ref = match.group(1)
        if ref.startswith(("./", "docker://")) or SHA.search(ref):
            continue
        found.append((number, ref))
    return found


def main(paths):
    failed = False
    for path in paths:
        with (sys.stdin if path == "-" else open(path, encoding="utf-8")) as handle:
            for number, ref in unpinned(handle.read()):
                print(f"{path}:{number}: {ref} is not pinned to a full commit SHA")
                failed = True
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
