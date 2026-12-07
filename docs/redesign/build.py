"""Build the offline FitDiary design prototype from the checked-in screen sources."""
import argparse
import base64
import json
import re
from pathlib import Path

HERE = Path(__file__).resolve().parent
PROJECT = HERE.parents[1]
SCRIPTS = ("app.js", "workout.js", "diary.js", "food.js", "settings.js")
ART = {
    "barbell_bench_press": 1, "leg_press": 1, "seated_cable_row": 1,
    "seated_leg_curl": 1, "lat_pulldown": 3, "triceps_pushdown": 1,
    "pullup": 1, "lateral_raise": 1, "dumbbell_curl": 1,
}


def read(name):
    return (HERE / name).read_text(encoding="utf-8")


def js_object(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":")).replace("</", "<\\/")


def build():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="standalone HTML output file")
    parser.add_argument("--fragment", type=Path, help="optional inline preview")
    parser.add_argument("--icons", type=Path, help="refresh the vendored subset from lucide-static 0.468.0")
    args = parser.parse_args()
    scripts = "\n".join(read(name) for name in SCRIPTS)
    if args.icons:
        names = set(re.findall(r"""['"]([a-z][a-z0-9-]*)['"]""", scripts))
        icons = {}
        for name in sorted(names):
            item = args.icons / (name + ".svg")
            if item.is_file():
                icons[name] = re.search(r"<svg\b[^>]*>([\s\S]*?)</svg>", item.read_text(encoding="utf-8"))[1].strip()
        (HERE / "icons.json").write_text(json.dumps(icons, indent=1) + "\n", encoding="utf-8")
    artwork = {}
    for name, index in ART.items():
        path = PROJECT / "app/src/main/res/drawable-nodpi" / f"exercise_{name}_{index}.png"
        artwork[name] = "data:image/png;base64," + base64.b64encode(path.read_bytes()).decode("ascii")
    style = read("style.css")
    license_text = read("LICENSE-lucide.txt")
    init = "window.FitIcons=" + js_object(json.loads(read("icons.json"))) + ";\nwindow.FitArt=" + js_object(artwork) + ";\n"
    # In both forms the actual sources and artwork are local. The demo never uploads inputs.
    fragment = read("frame.html") + "\n<style>\n" + style + "\n</style>\n<script>\n/*\n" + license_text + "\n*/\n" + init + scripts + "\nwindow.FitUI.init();\n</script>\n"
    output = '<!doctype html><html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="color-scheme" content="light dark"><title>FitDiary · Макеты приложения</title><style>body{margin:0;background:light-dark(#f5f5ec,#1a2820)}@media(min-width:676px){#fitdiary-studio{min-height:100dvh}}</style></head><body>' + fragment + '</body></html>\n'
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(output, encoding="utf-8")
    if args.fragment:
        args.fragment.parent.mkdir(parents=True, exist_ok=True)
        args.fragment.write_text(fragment, encoding="utf-8")
    print(f"{args.output} ({len(output.encode('utf-8')):,} bytes)")


if __name__ == "__main__":
    build()
