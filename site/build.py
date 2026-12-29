#!/usr/bin/env python3
"""Builds the compatibility site from games.json and the results written in the app's patches.

usage: site/build.py OUT      write the site to OUT
       site/build.py --readme update the games table of README.md
"""
from html import escape
import json
from pathlib import Path
import re
import shutil
import sys

SITE = Path(__file__).resolve().parent
ROOT = SITE.parent
REPO = 'https://github.com/DanielD2G/Steamroid'
STATUS = {
    'playable': ('Playable', '🟢'),
    'stutters': ('Playable with stutter', '🟠'),
    'starts': ('Starts, not playable', '🔴'),
    'broken': ('Does not start', '🔴'),
}
REPORT = {'device', 'date', 'black', 'status', 'output', 'fps', 'scenes', 'steamroid', 'game_settings', 'how'}
MONTHS = 'January February March April May June July August September October November December'.split()


def load():
    data = json.loads((SITE / 'games.json').read_text('utf-8'))
    slugs = set()
    for game in data['games']:
        name = game['name']
        if not re.fullmatch(r'[a-z0-9-]+', game['slug']) or game['slug'] in slugs:
            raise ValueError(f'{name}: the slug must be unique, in lower case with hyphens')
        slugs.add(game['slug'])
        if not game['image'].startswith('https://') or not game['app'].isdigit() or not game['reports']:
            raise ValueError(f'{name}: needs an https image, a Steam app id and at least one report')
        for report in game['reports']:
            if set(report) != REPORT:
                raise ValueError(f'{name}: missing or unknown fields {sorted(set(report) ^ REPORT)}')
            if report['status'] not in STATUS or report['device'] not in data['devices']:
                raise ValueError(f"{name}: unknown status or device")
            if not re.fullmatch(r'\d{4}-(0[1-9]|1[0-2])', report['date']):
                raise ValueError(f"{name}: the date is a year and month, such as 2026-12")
    return data


def patch_results():
    """Each try of a patch, by Steam app id."""
    found = {}
    for file in sorted((ROOT / 'app/src/main/assets/patches').glob('*.json')):
        patch = json.loads(file.read_text('utf-8'))
        for result in patch['results']:
            found.setdefault(result['app'], []).append((patch, result))
    return found


def month(date):
    year, number = date.split('-')[:2]
    return f'{MONTHS[int(number) - 1]} {year}'


def page(title, description, body, up='', script=''):
    return f'''<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{escape(title)}</title>
<meta name="description" content="{escape(description)}">
<meta property="og:title" content="{escape(title)}">
<meta property="og:description" content="{escape(description)}">
<meta name="theme-color" content="#0b0f14">
<link rel="icon" href="{up}mark.svg" type="image/svg+xml">
<link rel="stylesheet" href="{up}style.css">
</head>
<body>
<a class="skip" href="#main">Skip to content</a>
<header class="bar">
<a class="brand" href="{up or './'}"><img src="{up}mark.svg" alt="" width="32" height="32">Steamroid</a>
<nav aria-label="Site"><a href="{REPO}/releases">Download</a><a href="{REPO}">Source code</a></nav>
</header>
<main id="main">
{body}
</main>
<footer>
<p>Steamroid is not affiliated with Valve or with the makers of these games. Game images come from Steam and belong to their owners.</p>
</footer>
{script}</body>
</html>
'''


def status(report):
    return f'<span class="status {report["status"]}">{STATUS[report["status"]][0]}</span>'


def index(data):
    rows = []
    for game in data['games']:
        report = game['reports'][0]
        device = data['devices'][report['device']]['name']
        names = ' '.join([game['name'], *(data['devices'][r['device']]['name'] for r in game['reports'])]).lower()
        rows.append(f'''<li data-status="{report['status']}" data-search="{escape(names)}"><a class="game" href="{game['slug']}/">
<img src="{escape(game['image'])}" alt="" width="460" height="215" loading="lazy">
<span class="name"><strong>{escape(game['name'])}</strong>{status(report)}</span>
<span class="where">{escape(report['output'])}<small>{escape(device)}</small></span>
<span class="fps"><b>{escape(report['fps'])}</b> FPS</span>
</a></li>''')
    used = [key for key in STATUS if any(g['reports'][0]['status'] == key for g in data['games'])]
    tabs = ''.join(f'<button type="button" data-filter="{key}" aria-pressed="false">{STATUS[key][0]}</button>' for key in used)
    body = f'''<h1>Games that run on Steamroid</h1>
<p class="lead">Windows games from Steam, tried on real Android devices. Open one to see the hardware and the settings we used.</p>
<div class="find" hidden>
<div class="tabs" role="group" aria-label="Result"><button type="button" data-filter="" aria-pressed="true">All</button>{tabs}</div>
<input type="search" placeholder="Search games or devices" aria-label="Search games or devices">
</div>
<ul class="games">
{chr(10).join(rows)}
</ul>
<p class="none" role="status" hidden>No game here matches. Try another name or choose All.</p>
<section class="about">
<h2>What the results mean</h2>
<p><strong>Playable</strong> means we reached gameplay and could play the scenes listed. Other levels, game updates and devices may behave differently.</p>
<p>The resolution is the one sent to the screen. A game that upscales draws at a lower one.</p>
</section>'''
    return page('Games that run on Steamroid', 'Windows games tried on Android with Steamroid: frame rates, hardware and settings.',
                body, script='<script src="site.js"></script>\n')


def facts(title, rows, missing='Not recorded'):
    inside = ''.join(f'<div><dt>{escape(k)}</dt><dd>{escape(v)}</dd></div>' for k, v in rows)
    return f'<section><h3>{title}</h3>' + (f'<dl>{inside}</dl>' if rows else f'<p class="missing">{missing}</p>') + '</section>'


def game_page(data, game, patches):
    parts = []
    for report in game['reports']:
        device = data['devices'][report['device']]
        parts.append(f'''<article class="report">
<h2>{escape(device['name'])}</h2>
<p class="how">{escape(report['how'])}</p>
<div class="facts">
{facts('Performance', [*report['scenes'], ['Resolution', report['output']]])}
{facts('Steamroid settings', report['steamroid'])}
{facts('Settings in the game', report['game_settings'])}
{facts('Hardware', [['Processor', device['processor']], ['GPU', device['gpu']], ['Screen', device['screen']], ['Android', device['android']], ['Model', device['model']]])}
{facts('Tested with', [['Black', report['black']], ['Date', month(report['date'])]])}
</div>
</article>''')
    if patches:
        items = []
        for patch, result in patches:
            fps = result.get('fps')
            change = f'<span class="change">{fps[0]} to {fps[1]} FPS</span>' if fps and fps[0] != fps[1] else ''
            look = 'Changes the image.' if patch['changes_image'] else 'Leaves the image as it is.'
            items.append(f'''<li><h3>{escape(patch['name']['en'])}{change}</h3>
<p>{escape(patch['about']['en'])} {look}</p>
<p class="note">{escape(result.get('note', ''))} Tried in {month(result['date'])} with Black {escape(result['black'])}.</p></li>''')
        parts.append(f'''<section class="patches"><h2>Patches we tried</h2>
<p>Steamroid can apply these from the game's page. They were tried on their own, so their figures can come from another scene or version.</p>
<ul>{''.join(items)}</ul></section>''')
    first = game['reports'][0]
    body = f'''<div class="hero">
<img class="glow" src="{escape(game['image'])}" alt="">
<img class="art" src="{escape(game['image'])}" alt="" width="460" height="215">
<div><h1>{escape(game['name'])}</h1>
<p>{status(first)}<span class="big"><b>{escape(first['fps'])}</b> FPS at {escape(first['output'])}</span></p>
<p class="actions"><a class="button" href="../">All games</a><a class="button" href="https://store.steampowered.com/app/{game['app']}/">See on Steam</a></p></div>
</div>
{chr(10).join(parts)}'''
    return page(f"{game['name']} on Steamroid", f"{STATUS[first['status']][0]} on Android: {first['fps']} FPS at {first['output']}. Hardware and settings used.", body, '../')


def table(data):
    lines = ['| Game | Result | Resolution | Frame rate |', '| :--- | :--- | :--- | :--- |']
    for game in data['games']:
        report = game['reports'][0]
        words, dot = STATUS[report['status']]
        lines.append(f"| **[{game['name']}](https://danield2g.github.io/Steamroid/{game['slug']}/)** | {dot} {words} | {report['output']} | {report['fps']} FPS |")
    return '\n'.join(lines)


def readme(text, data):
    start, end = '<!-- games -->', '<!-- /games -->'
    head, rest = text.split(start)
    return f'{head}{start}\n{table(data)}\n{end}{rest.split(end)[1]}'


def build(out):
    data, patches = load(), patch_results()
    out.mkdir(parents=True, exist_ok=True)
    for name in ('style.css', 'site.js'):
        shutil.copyfile(SITE / name, out / name)
    shutil.copyfile(ROOT / 'artwork/steamroid-mark.svg', out / 'mark.svg')
    shutil.copyfile(ROOT / 'app/src/main/res/font/figtree.ttf', out / 'figtree.ttf')
    (out / 'index.html').write_text(index(data), 'utf-8')
    for game in data['games']:
        (out / game['slug']).mkdir(exist_ok=True)
        (out / game['slug'] / 'index.html').write_text(game_page(data, game, patches.get(game['app'], [])), 'utf-8')


if __name__ == '__main__':
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    if sys.argv[1] == '--readme':
        file = ROOT / 'README.md'
        file.write_text(readme(file.read_text('utf-8'), load()), 'utf-8')
    else:
        build(Path(sys.argv[1]))
