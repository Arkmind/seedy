#!/usr/bin/env python3
"""Builds the developer docs (docs/*.md) into HTML pages for GitHub Pages.

    python3 scripts/build-docs.py --out artifacts/docs

The Markdown goes through GitHub's own renderer (`gh api markdown`), so the pages read as the files do on GitHub;
`gh` must be signed in, or have GH_TOKEN set (the release workflow does). Links between the files become links between
the pages, README.md becomes index.html.
"""
import argparse
import html
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOCS = ROOT / "docs"
# The order of the side menu, and its labels.
PAGES = [
    ("README.md", "Overview"),
    ("api-keys.md", "API keys"),
    ("jellyfin-api.md", "Jellyfin routes"),
    ("seedy-api.md", "Seedy routes"),
    ("examples.md", "Examples"),
]

CSS = """
:root { color-scheme: dark; --bg: #0e0e0e; --panel: #141414; --surface: #1f1f1f; --line: #262626; --text: #e0e0e0;
  --text-2: #a1a1a1; --text-3: #8c8c8c; --accent: #ff9fff; --ok: #9fe0b0; --warn: #ffc98a; }
* { box-sizing: border-box; }
html { background: var(--bg); }
body { margin: 0; color: var(--text); font: 16px/1.65 "Noto Sans", system-ui, -apple-system, "Segoe UI", sans-serif; }
a { color: var(--accent); text-underline-offset: 3px; }
.layout { display: flex; gap: 56px; max-width: 1180px; margin: 0 auto; padding: 40px 32px 96px; }
nav { flex: none; width: 220px; position: sticky; top: 40px; align-self: flex-start; display: flex; flex-direction: column; gap: 4px; }
.brand { display: flex; align-items: center; gap: 10px; margin-bottom: 24px; color: #fff; font-weight: 800; font-size: 20px; text-decoration: none; }
.brand b { display: inline-flex; align-items: center; justify-content: center; width: 32px; height: 32px; border-radius: 9px; background: #f0f0f0; color: #0e0e0e; font-size: 17px; }
.brand span { color: var(--text-3); font-weight: 600; font-size: 15px; }
nav a.page { padding: 9px 14px; border-radius: 12px; color: var(--text); font-weight: 700; font-size: 15px; text-decoration: none; }
nav a.page:hover { background: var(--surface); }
nav a.page[aria-current] { background: #f0f0f0; color: #0e0e0e; }
nav .out { margin-top: 20px; padding: 0 14px; font-size: 14px; color: var(--text-3); }
nav .out a { color: var(--text-2); }
main { flex: 1; min-width: 0; max-width: 820px; }
h1 { margin: 0 0 16px; font-size: 44px; line-height: 1.1; font-weight: 900; color: #fff; letter-spacing: -0.01em; }
h2 { margin: 48px 0 12px; font-size: 26px; line-height: 1.25; font-weight: 800; color: #fff; }
h3 { margin: 32px 0 8px; font-size: 19px; font-weight: 800; color: #fff; }
h1 a.anchor, h2 a.anchor, h3 a.anchor { display: none; }
p, ul, ol { margin: 0 0 16px; }
li { margin: 4px 0; }
li > p { margin: 0; }
strong { color: #fff; }
code { padding: 2px 6px; border-radius: 6px; background: var(--surface); font: 0.88em/1.5 "Noto Sans Mono", ui-monospace, "SFMono-Regular", Menlo, Consolas, monospace; color: #fff; }
pre { margin: 0 0 20px; padding: 16px 20px; overflow-x: auto; border-radius: 14px; background: var(--panel); box-shadow: inset 0 0 0 1px var(--line); }
pre, pre code { font: 14px/1.6 "Noto Sans Mono", ui-monospace, "SFMono-Regular", Menlo, Consolas, monospace; }
pre code { padding: 0; background: none; }
.highlight { margin: 0 0 20px; }
.highlight pre { margin: 0; }
.pl-c { color: var(--text-3); font-style: italic; }
.pl-s, .pl-s1 .pl-s, .pl-pds, .pl-sr { color: var(--ok); }
.pl-k, .pl-kos { color: var(--accent); }
.pl-c1, .pl-cce, .pl-v, .pl-smi { color: #9ecbff; }
.pl-en, .pl-ent, .pl-e { color: var(--warn); }
table { width: 100%; margin: 0 0 24px; border-collapse: collapse; font-size: 15px; background: var(--panel); border-radius: 14px; overflow: hidden; }
th { text-align: left; padding: 12px 16px; font-size: 12px; font-weight: 700; letter-spacing: 0.08em; text-transform: uppercase; color: var(--text-3); }
td { padding: 11px 16px; border-top: 1px solid var(--line); vertical-align: top; }
td code { white-space: nowrap; }
blockquote { margin: 0 0 16px; padding: 4px 18px; border-left: 3px solid var(--accent); color: var(--text-2); }
.markdown-alert { margin: 0 0 20px; padding: 14px 18px; border-radius: 14px; background: var(--panel); box-shadow: inset 0 0 0 1px var(--line); }
.markdown-alert-title { display: flex; align-items: center; gap: 8px; font-weight: 800; color: #fff; }
.markdown-alert svg { fill: currentColor; }
footer { margin-top: 64px; padding-top: 20px; border-top: 1px solid var(--line); font-size: 14px; color: var(--text-3); }
footer a { color: var(--text-2); }
@media (max-width: 860px) {
  .layout { flex-direction: column; gap: 24px; padding: 24px 18px 64px; }
  nav { position: static; width: auto; flex-direction: row; flex-wrap: wrap; }
  .brand { width: 100%; margin-bottom: 8px; }
  nav .out { display: none; }
  h1 { font-size: 34px; }
  td code { white-space: normal; }
}
"""


def slug(text: str) -> str:
    """The id GitHub gives a heading: lower case, punctuation dropped, spaces to dashes."""
    text = re.sub(r"<[^>]+>", "", html.unescape(text)).strip().lower()
    text = re.sub(r"[^\w\- ]", "", text)
    return text.replace(" ", "-")


def page_name(md: str) -> str:
    return "index.html" if md == "README.md" else md[:-3] + ".html"


def render(path: Path) -> str:
    out = subprocess.run(
        ["gh", "api", "-X", "POST", "markdown", "-f", "mode=markdown", "-F", f"text=@{path}"],
        check=True, capture_output=True, text=True,
    ).stdout

    seen: dict[str, int] = {}

    def heading(m: re.Match) -> str:
        level, attrs, inner = m.group(1), m.group(2), m.group(3)
        base = slug(inner)
        n = seen.get(base, 0)
        seen[base] = n + 1
        hid = base if n == 0 else f"{base}-{n}"
        return f'<h{level}{attrs} id="{hid}">{inner}<a class="anchor" href="#{hid}" aria-hidden="true">#</a></h{level}>'

    out = re.sub(r"<h([1-4])([^>]*)>(.*?)</h\1>", heading, out, flags=re.S)

    def link(m: re.Match) -> str:
        target, anchor = m.group(1), m.group(2) or ""
        if "/" in target or not (DOCS / target).exists():
            return m.group(0)
        return f'href="{page_name(target)}{anchor}"'

    return re.sub(r'href="([^"#:]+\.md)(#[^"]*)?"', link, out)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--out", required=True, help="folder to write the pages to (emptied first)")
    ap.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", "Arkmind/seedy"), help="owner/name, for links")
    args = ap.parse_args()

    known = {name for name, _ in PAGES}
    missing = sorted(p.name for p in DOCS.glob("*.md") if p.name not in known)
    if missing:
        print(f"Add these to PAGES in {Path(__file__).name}: {', '.join(missing)}", file=sys.stderr)
        return 1

    out = Path(args.out)
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True)
    source = f"https://github.com/{args.repo}/blob/master/docs"

    for md, label in PAGES:
        body = render(DOCS / md)
        h1 = re.search(r"<h1[^>]*>(.*?)<a class", body, re.S)
        title = re.sub(r"<[^>]+>", "", h1.group(1)).strip() if h1 else label
        nav = "\n".join(
            f'<a class="page" href="{page_name(name)}"{" aria-current=page" if name == md else ""}>{html.escape(text)}</a>'
            for name, text in PAGES
        )
        page = f"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{html.escape(title)} • Seedy docs</title>
<link rel="icon" href="../thumb.png">
<style>{CSS}</style>
</head>
<body>
<div class="layout">
<nav aria-label="Docs">
<a class="brand" href="index.html"><b>S</b>Seedy <span>docs</span></a>
{nav}
<p class="out"><a href="https://github.com/{args.repo}">Seedy on GitHub</a></p>
</nav>
<main>
{body}
<footer>Something wrong or missing? <a href="{source}/{md}">This page on GitHub</a>.</footer>
</main>
</div>
</body>
</html>
"""
        (out / page_name(md)).write_text(page, encoding="utf-8")
        print(f"  {page_name(md)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
