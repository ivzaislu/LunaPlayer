#!/usr/bin/env python3
"""Консервативный аудит drawable-ресурсов. Ничего не удаляет."""

import argparse
import re
import subprocess
from collections import defaultdict
from pathlib import Path


BINARY_SUFFIXES = {'.aar', '.jar', '.bin', '.png', '.jpg', '.jpeg', '.webp', '.gif', '.ico', '.so', '.ttf', '.otf', '.pdf', '.zip', '.apk'}
DYNAMIC = re.compile(r'\bgetIdentifier\s*\(|\bgetDeclaredField\s*\(|\bgetField\s*\(|R\.drawable\s*(?:::class|\.class)')


def repo_files(root):
    result = subprocess.check_output(
        ['git', '-C', str(root), 'ls-files', '-z', '--cached', '--others', '--exclude-standard']
    )
    return sorted(set(p.decode('utf-8') for p in result.split(b'\0') if p))


def audit(root, paths):
    definitions = defaultdict(list)
    for path in paths:
        match = re.fullmatch(r'app/src/[^/]+/res/drawable(?:-[^/]+)?/([a-z0-9_]+)(?:\.9)?\.[^/]+', path)
        if match and (root / path).is_file():
            definitions[match[1]].append(path)
    refs = defaultdict(set)
    dynamic, unreadable, skipped = [], [], []
    pattern = re.compile(r'(?<![A-Za-z0-9_])(?:' + '|'.join(map(re.escape, sorted(definitions))) + r')(?![A-Za-z0-9_])') if definitions else None
    for path in paths:
        file = root / path
        if file.suffix.lower() in BINARY_SUFFIXES:
            skipped.append(path)
            continue
        try:
            if file.is_symlink():
                raise OSError('symlink')
            content = file.read_text(encoding='utf-8')
        except (OSError, UnicodeError):
            unreadable.append(path)
            continue
        if '\0' in content:
            unreadable.append(path)
            continue
        if pattern:
            for match in pattern.finditer(content):
                refs[match[0]].add(path)
        if path.startswith('app/src/') and DYNAMIC.search(content):
            dynamic.append(path)
    # Только одиночные базовые XML, не mipmap, не варианты drawable-qualifier и не бинарные ресурсы.
    candidates = sorted(name for name, files in definitions.items()
                        if files == [f'app/src/main/res/drawable/{name}.xml'] and not refs[name])
    return dict(definitions=definitions, refs=refs, candidates=candidates,
                dynamic=sorted(dynamic), unreadable=sorted(unreadable), skipped=sorted(skipped))


def report(result):
    print('# Luna drawable audit')
    print(f"\nResource names: {len(result['definitions'])}; unreferenced base XML candidates: {len(result['candidates'])}.")
    print('\nCandidates are not proven safe to delete. Review dynamic access, binary dependencies and Android Lint.')
    for name in result['candidates']:
        print(f'- `app/src/main/res/drawable/{name}.xml`')
    print('\n## Referenced resources')
    for name, paths in sorted(result['refs'].items()):
        if paths:
            print(f'- `{name}`: ' + ', '.join(f'`{path}`' for path in sorted(paths)))
    for key, title in [('dynamic', 'Potential dynamic resource access'), ('unreadable', 'Unscanned text (review required)'), ('skipped', 'Excluded binary files')]:
        print(f'\n## {title}')
        if not result[key]:
            print('None.')
        for path in result[key]:
            print(f'- `{path}`')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=Path(__file__).resolve().parents[1])
    args = parser.parse_args()
    root = args.root.resolve()
    result = audit(root, repo_files(root))
    report(result)
    return 1 if result['unreadable'] else 0


if __name__ == '__main__':
    raise SystemExit(main())
