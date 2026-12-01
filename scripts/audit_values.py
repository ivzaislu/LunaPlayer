#!/usr/bin/env python3
"""Консервативный аудит стилей, цветов и строк. Ничего не удаляет."""

import re
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path

from audit_drawables import BINARY_SUFFIXES, DYNAMIC, repo_files


TYPES = {'style', 'color', 'string', 'plurals'}
VALUES = re.compile(r'app/src/[^/]+/res/values(?:-[^/]+)?/[^/]+\.xml')
COLOR = re.compile(r'app/src/[^/]+/res/color(?:-[^/]+)?/([a-z0-9_]+)\.xml')
DECLARATION = re.compile(r'<(style|color|string|plurals)\b[^<>]*?\bname\s*=\s*(["\'])([^"\']+)\2')


def audit(root, paths):
    definitions = defaultdict(set)
    refs = defaultdict(set)
    texts = {}
    unreadable = []
    dynamic = []
    for path in paths:
        file = root / path
        if file.suffix.lower() in BINARY_SUFFIXES:
            continue
        try:
            if file.is_symlink():
                raise OSError('symlink')
            content = file.read_text(encoding='utf-8')
            if '\0' in content:
                raise ValueError('binary content')
        except (OSError, UnicodeError, ValueError):
            unreadable.append(path)
            continue
        texts[path] = content
        if path.startswith('app/src/') and DYNAMIC.search(content):
            dynamic.append(path)
        color = COLOR.fullmatch(path)
        if color:
            definitions[('color', color[1])].add(path)
        if not VALUES.fullmatch(path):
            continue
        try:
            document = ET.fromstring(content)
        except ET.ParseError:
            unreadable.append(path)
            continue
        for node in document:
            kind = node.get('type') if node.tag == 'item' else node.tag
            name = node.get('name')
            if kind not in TYPES or not name:
                continue
            definitions[(kind, name)].add(path)
            # Неявный родитель A.B — A, если parent не задан явно.
            if kind == 'style' and '.' in name and 'parent' not in node.attrib:
                refs[('style', name.rsplit('.', 1)[0])].add(path)

    # Имена без типа тоже считаем ссылками: лучше оставить лишнее, чем удалить нужное.
    aliases = defaultdict(set)
    for key in definitions:
        kind, name = key
        aliases[name].add(key)
        if kind == 'style':
            aliases[name.replace('.', '_')].add(key)
    pattern = (re.compile(r'(?<![A-Za-z0-9_])(?:' +
                          '|'.join(map(re.escape, sorted(aliases, key=lambda x: (-len(x), x)))) +
                          r')(?![A-Za-z0-9_])') if aliases else None)
    if pattern:
        for path, content in texts.items():
            if VALUES.fullmatch(path):
                # Игнорируем имя определения, но не содержимое и не атрибут parent.
                # <item type="..."> оставляем консервативно как ссылку.
                content = DECLARATION.sub(
                    lambda m: m[0][:m.start(3)-m.start()] +
                    ' ' * len(m[3]) + m[0][m.end(3)-m.start():],
                    content)
            for match in pattern.finditer(content):
                for key in aliases[match[0]]:
                    refs[key].add(path)

    candidates = sorted(key for key in definitions if not refs[key])
    return definitions, refs, candidates, sorted(set(unreadable)), sorted(dynamic)


def main():
    root = Path(__file__).resolve().parents[1]
    definitions, refs, candidates, unreadable, dynamic = audit(root, repo_files(root))
    print('# Luna values audit')
    print(f'\nDefinitions: {len(definitions)}; candidates: {len(candidates)}.')
    print('Candidates require manual review; no resources are removed automatically.')
    for kind, name in candidates:
        print(f'- {kind}/{name}: ' + ', '.join(sorted(definitions[(kind, name)])))
    print('\n## Referenced values')
    for (kind, name), paths in sorted(refs.items()):
        if paths:
            print(f'- {kind}/{name}: ' + ', '.join(sorted(paths)))
    print('\n## Potential dynamic access')
    for path in dynamic:
        print(f'- {path}')
    print('\n## Unscanned text or XML')
    for path in unreadable:
        print(f'- {path}')
    if not unreadable:
        print('None.')
    return 1 if unreadable else 0


if __name__ == '__main__':
    raise SystemExit(main())
