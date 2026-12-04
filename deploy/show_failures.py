"""Print why the offline checks failed: the errors list and the first test failure. Used by setup-car.sh.
With --notes, print only their notes, one a line (a pass can have them: a slower computer, 1.9.3)."""
import json
import sys

notes_only = sys.argv[1] == "--notes"
text = open(sys.argv[-1], encoding="utf-8", errors="replace").read()
start = text.rfind('{"offline_preflight_pass"')
if start < 0:
    start = text.rfind('"offline_preflight_pass"')
    start = text.rfind("{", 0, start)
if start >= 0:
    try:
        result = json.JSONDecoder().raw_decode(text[start:])[0]
        if notes_only:
            for note in result.get("notes", []):
                print(str(note))
            sys.exit(0)
        for error in result.get("errors", []):
            print("    " + str(error))
    except ValueError:
        pass
if notes_only:
    sys.exit(0)
first = text.find("=" * 70)
if first >= 0:
    print("\n".join("    " + line for line in text[first:].splitlines()[:40]))
