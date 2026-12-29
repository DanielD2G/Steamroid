#!/usr/bin/env python3
"""Write what identifies this build (its commit and a label with the branch) as a Java properties resource.

These values change with every commit. Compiled into BuildConfig they would invalidate Gradle's
configuration and the Kotlin compilation each time.
"""
import json
import os
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]


def git(*arguments, root=ROOT):
    result = subprocess.run(['git', '-C', str(root), *arguments], capture_output=True, text=True)
    return result.stdout.strip() if result.returncode == 0 else None


def label(env, root=ROOT):
    text = env.get('DROIDDECK_BUILD_LABEL', '')
    if not text.strip() and env.get('GITHUB_EVENT_NAME') == 'pull_request_target' and env.get('GITHUB_EVENT_PATH'):
        try:
            pull = json.loads(Path(env['GITHUB_EVENT_PATH']).read_text()).get('pull_request') or {}
            text = f"pr{pull['number']} at {pull['head']['sha'][:7]}"
        except (OSError, ValueError, KeyError, TypeError, AttributeError):
            pass
    if not text.strip():
        branch = env.get('GITHUB_REF_NAME') or git('branch', '--show-current', root=root) or 'local'
        commit = env.get('GITHUB_SHA', '')[:7] or git('rev-parse', '--short=7', 'HEAD', root=root) or 'unknown'
        text = f'{branch} at {commit}'
    origin = 'remote' if env.get('GITHUB_ACTIONS') == 'true' else 'local'
    tree = env.get('DROIDDECK_BUILD_TREE_STATE')
    if tree not in ('clean', 'dirty'):
        status = git('status', '--porcelain', root=root)
        tree = 'unknown' if status is None else 'dirty' if status else 'clean'
    return f'{origin} {tree} · {text}'


def collect(env, root=ROOT):
    commit = env.get('DROIDDECK_SOURCE_COMMIT') or env.get('GITHUB_SHA') or git('rev-parse', 'HEAD', root=root) or ''
    time = git('show', '-s', '--format=%ct', '--end-of-options', commit, root=root) or ''
    return {
        'label': label(env, root),
        'commit': commit,
        'black': (git('rev-parse', '--short=7', 'HEAD', root=Path(env['BLACK_SOURCE'])) if env.get('BLACK_SOURCE') else
                  git('rev-parse', '--short=7', '--verify', '--quiet', 'HEAD:external/Black', root=root)) or '',
        'commitTime': str(int(time) * 1000) if time.isdigit() else '0',
    }


def properties(values):
    def escape(text):
        text = text.replace('\r', ' ').replace('\n', ' ').replace('\\', '\\\\')
        if text.startswith(' '):
            text = '\\' + text
        units = text.encode('utf-16-be')
        return ''.join(chr(unit) if 32 <= unit < 127 else f'\\u{unit:04x}'
                       for unit in (int.from_bytes(units[i:i + 2], 'big') for i in range(0, len(units), 2)))
    return ''.join(f'{name}={escape(value)}\n' for name, value in values.items())


def main(target):
    target = Path(target)
    text = properties(collect(os.environ))
    if not target.is_file() or target.read_text('ascii') != text:
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, 'ascii')


if __name__ == '__main__':
    main(sys.argv[1])
