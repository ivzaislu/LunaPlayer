#!/usr/bin/env python3
"""Проверка идентичности Luna и отчёт по наследию DDDPlayer. Ничего не изменяет."""
import argparse
import re
import xml.etree.ElementTree as ET
from pathlib import Path

from audit_drawables import BINARY_SUFFIXES, repo_files

ANDROID = '{http://schemas.android.com/apk/res/android}'
APP_ID = 'com.justplus.player.luna'
NAMESPACE = 'com.lunaplayer'
OLD_PACKAGE = 'top.rootu.dddplayer'
BRIDGE = 'app/src/main/java/top/rootu/dddplayer/player/DoviBridge.kt'
FACADE = 'app/src/main/java/com/lunaplayer/player/DoviBridge.kt'
CPP = 'dovi/src/main/cpp/dovi_bridge.cpp'
LOCALES = ('values', 'values-be', 'values-ru', 'values-uk', 'values-zh-rCN')
LEGACY = re.compile(r'ddd[\s_-]*(?:video[\s_-]*)?player', re.I)
GL = re.compile(r'\b(?:GLSurfaceView|TextureView|GLES20|GLES30|EGL14|EGL10|OpenGL|glEsVersion|Cardboard|SphericalGLSurfaceView)\b', re.I)
DECLARATION = re.compile(r'^\s*(?:package|import)\s+top\.rootu\.dddplayer(?:\.|\b)', re.M)


# Compatibility and attribution are not application branding. Any other legacy
# name in shipping source/configuration must be reviewed before it is accepted.
RUNTIME_LEGACY = {
    BRIDGE: re.compile(r'^\s*package top\.rootu\.dddplayer\.player\s*
    errors, legacy, graphics, unscanned = [], [], [], []
    legacy_paths, skipped_binary = [], []
    approved_runtime, unexpected_runtime = [], []

    def require(condition, message):
        if not condition:
            errors.append(message)

    def read(path):
        try:
            file = root / path
            if file.is_symlink():
                raise OSError('symlink')
            return file.read_text(encoding='utf-8')
        except (OSError, UnicodeError):
            errors.append(f'Cannot read {path}')
            return ''

    def xml(path):
        try:
            return ET.fromstring(read(path))
        except ET.ParseError:
            errors.append(f'Invalid XML: {path}')
            return ET.Element('invalid')

    def assigned(content, key, value):
        return bool(re.search(r'(?m)^\s*' + re.escape(key) + r'\s*=\s*"' + re.escape(value) + r'"\s*$', content))

    build = read('app/build.gradle.kts')
    require(assigned(build, 'namespace', NAMESPACE), 'Unexpected app namespace')
    require(assigned(build, 'applicationId', APP_ID), 'Unexpected applicationId')
    require(assigned(read('settings.gradle.kts'), 'rootProject.name', 'Luna Player'), 'Unexpected project name')

    app = xml('app/src/main/AndroidManifest.xml').find('application')
    require(app is not None, 'Missing manifest application')
    if app is not None:
        require(app.get(ANDROID + 'name') == NAMESPACE + '.App', 'Unexpected application class')
        require(app.get(ANDROID + 'label') == '@string/app_name', 'Unexpected application label')
        for component in app:
            if component.tag in ('activity', 'activity-alias', 'service', 'receiver', 'provider'):
                for key in ('name', 'targetActivity'):
                    require(not component.get(ANDROID + key, '').startswith(OLD_PACKAGE),
                            'Legacy manifest component')
        activities = {a.get(ANDROID + 'name'): a for a in app.findall('activity')}
        player = activities.get(NAMESPACE + '.ui.PlayerActivity')
        browser = activities.get(NAMESPACE + '.ui.FileBrowserActivity')
        require(player is not None and player.get(ANDROID + 'exported') == 'true', 'Missing external player entry point')
        require(player is not None and player.get(ANDROID + 'supportsPictureInPicture') == 'true', 'Missing PiP declaration')
        if player is not None:
            require(any(f.find('data') is None and
                        any(a.get(ANDROID + 'name') == 'android.intent.action.VIEW' for a in f.findall('action')) and
                        any(c.get(ANDROID + 'name') == 'android.intent.category.DEFAULT' for c in f.findall('category'))
                        for f in player.findall('intent-filter')), 'Missing URI-free Just+ VIEW entry point')
        require(browser is not None and browser.get(ANDROID + 'exported') == 'true', 'Missing library entry point')
        if browser is not None:
            categories = {c.get(ANDROID + 'name') for f in browser.findall('intent-filter') for c in f.findall('category')}
            require({'android.intent.category.LAUNCHER', 'android.intent.category.LEANBACK_LAUNCHER'} <= categories,
                    'Missing mobile or TV launcher')
        require(any(p.get(ANDROID + 'authorities') == '\x24{applicationId}.provider' for p in app.findall('provider')),
                'Unexpected FileProvider authority')

    for locale in LOCALES:
        labels = xml(f'app/src/main/res/{locale}/strings.xml').findall("string[@name='app_name']")
        require(len(labels) == 1 and labels[0].text == 'Luna Player', f'Unexpected app name: {locale}')

    layout = xml('app/src/main/res/layout/player_fragment.xml')
    surfaces = [node for node in layout.iter() if node.tag.split('.')[-1] in ('SurfaceView', 'TextureView', 'GLSurfaceView')]
    require(len(surfaces) == 1 and surfaces[0].tag.split('.')[-1] == 'SurfaceView' and
            surfaces[0].get(ANDROID + 'id') == '@+id/surface_view_standard', 'Direct video surface changed')

    bridge, facade, native = read(BRIDGE), read(FACADE), read(CPP)
    require(f'package {OLD_PACKAGE}.player' in bridge, 'Legacy JNI class must remain compatible')
    require(f'import {OLD_PACKAGE}.player.DoviBridge as NativeBridge' in facade, 'JNI facade must preserve ABI')
    for symbol in ('nativeConvertDv7RpuToDv81', 'nativeIsConversionPathReady'):
        require(symbol in bridge and f'Java_top_rootu_dddplayer_player_DoviBridge_{symbol}' in native,
                f'JNI symbol mismatch: {symbol}')

    # Только пути и номера строк: содержимое конфигурации не попадает в отчёт.
    for path in paths:
        if LEGACY.search(path):
            legacy_paths.append(path)
            if shipping_path(path) and path != BRIDGE:
                errors.append(f'Unexpected legacy shipping path: {path}')
        file = root / path
        if file.suffix.lower() in BINARY_SUFFIXES:
            skipped_binary.append(path)
            continue
        try:
            if file.is_symlink():
                raise OSError('symlink')
            content = file.read_text(encoding='utf-8')
            if '\0' in content:
                raise UnicodeError('binary')
        except (OSError, UnicodeError):
            unscanned.append(path)
            continue
        if path.startswith('app/src/main/') and file.suffix in ('.kt', '.java'):
            if DECLARATION.search(content) and path not in (BRIDGE, FACADE):
                errors.append(f'Unexpected legacy namespace declaration: {path}')
        for number, line in enumerate(content.splitlines(), 1):
            if LEGACY.search(line):
                legacy.append((path, number))
                if shipping_path(path):
                    allowed = RUNTIME_LEGACY.get(path)
                    if allowed is not None and allowed.match(line):
                        approved_runtime.append((path, number))
                    else:
                        unexpected_runtime.append((path, number))
                        errors.append(f'Unexpected legacy shipping reference: {path}:{number}')
            if GL.search(line):
                graphics.append((path, number))
    return dict(errors=errors, legacy=legacy, legacy_paths=legacy_paths, graphics=graphics,
                unscanned=unscanned, skipped_binary=skipped_binary,
                approved_runtime=approved_runtime, unexpected_runtime=unexpected_runtime)


def report(result):
    print('# Luna identity and legacy audit')
    print('\nStatic identity checks: ' + ('FAILED' if result['errors'] else 'PASS'))
    for error in result['errors']:
        print(f'- {error}')
    for key, title in (('legacy', 'Legacy references (review, not automatic removal)'),
                       ('approved_runtime', 'Approved shipping references (ABI, storage, API, attribution)'),
                       ('unexpected_runtime', 'Unexpected shipping references (must review)'),
                       ('graphics', 'Graphics API references (review, not proof of dependency)')):
        print(f'\n## {title}')
        if not result[key]:
            print('None.')
        for path, number in result[key]:
            print(f'- {path}:{number}')
    print('\n## Legacy file paths (review, not automatic removal)')
    for path in result['legacy_paths']:
        print(f'- {path}')
    if not result['legacy_paths']:
        print('None.')
    print(f"\nBinary files excluded from text scan: {len(result['skipped_binary'])}")
    print('\n## Unscanned text')
    for path in result['unscanned']:
        print(f'- {path}')
    if not result['unscanned']:
        print('None.')
    print('\nBinary AARs, merged manifest and device capabilities require separate verification.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=Path(__file__).resolve().parents[1])
    root = parser.parse_args().root.resolve()
    result = audit(root, repo_files(root))
    report(result)
    return 1 if result['errors'] or result['unscanned'] else 0


if __name__ == '__main__':
    raise SystemExit(main())
),
    FACADE: re.compile(r'^\s*import top\.rootu\.dddplayer\.player\.DoviBridge as NativeBridge\s*
    errors, legacy, graphics, unscanned = [], [], [], []
    legacy_paths, skipped_binary = [], []

    def require(condition, message):
        if not condition:
            errors.append(message)

    def read(path):
        try:
            file = root / path
            if file.is_symlink():
                raise OSError('symlink')
            return file.read_text(encoding='utf-8')
        except (OSError, UnicodeError):
            errors.append(f'Cannot read {path}')
            return ''

    def xml(path):
        try:
            return ET.fromstring(read(path))
        except ET.ParseError:
            errors.append(f'Invalid XML: {path}')
            return ET.Element('invalid')

    def assigned(content, key, value):
        return bool(re.search(r'(?m)^\s*' + re.escape(key) + r'\s*=\s*"' + re.escape(value) + r'"\s*$', content))

    build = read('app/build.gradle.kts')
    require(assigned(build, 'namespace', NAMESPACE), 'Unexpected app namespace')
    require(assigned(build, 'applicationId', APP_ID), 'Unexpected applicationId')
    require(assigned(read('settings.gradle.kts'), 'rootProject.name', 'Luna Player'), 'Unexpected project name')

    app = xml('app/src/main/AndroidManifest.xml').find('application')
    require(app is not None, 'Missing manifest application')
    if app is not None:
        require(app.get(ANDROID + 'name') == NAMESPACE + '.App', 'Unexpected application class')
        require(app.get(ANDROID + 'label') == '@string/app_name', 'Unexpected application label')
        for component in app:
            if component.tag in ('activity', 'activity-alias', 'service', 'receiver', 'provider'):
                for key in ('name', 'targetActivity'):
                    require(not component.get(ANDROID + key, '').startswith(OLD_PACKAGE),
                            'Legacy manifest component')
        activities = {a.get(ANDROID + 'name'): a for a in app.findall('activity')}
        player = activities.get(NAMESPACE + '.ui.PlayerActivity')
        browser = activities.get(NAMESPACE + '.ui.FileBrowserActivity')
        require(player is not None and player.get(ANDROID + 'exported') == 'true', 'Missing external player entry point')
        require(player is not None and player.get(ANDROID + 'supportsPictureInPicture') == 'true', 'Missing PiP declaration')
        if player is not None:
            require(any(f.find('data') is None and
                        any(a.get(ANDROID + 'name') == 'android.intent.action.VIEW' for a in f.findall('action')) and
                        any(c.get(ANDROID + 'name') == 'android.intent.category.DEFAULT' for c in f.findall('category'))
                        for f in player.findall('intent-filter')), 'Missing URI-free Just+ VIEW entry point')
        require(browser is not None and browser.get(ANDROID + 'exported') == 'true', 'Missing library entry point')
        if browser is not None:
            categories = {c.get(ANDROID + 'name') for f in browser.findall('intent-filter') for c in f.findall('category')}
            require({'android.intent.category.LAUNCHER', 'android.intent.category.LEANBACK_LAUNCHER'} <= categories,
                    'Missing mobile or TV launcher')
        require(any(p.get(ANDROID + 'authorities') == '\x24{applicationId}.provider' for p in app.findall('provider')),
                'Unexpected FileProvider authority')

    for locale in LOCALES:
        labels = xml(f'app/src/main/res/{locale}/strings.xml').findall("string[@name='app_name']")
        require(len(labels) == 1 and labels[0].text == 'Luna Player', f'Unexpected app name: {locale}')

    layout = xml('app/src/main/res/layout/player_fragment.xml')
    surfaces = [node for node in layout.iter() if node.tag.split('.')[-1] in ('SurfaceView', 'TextureView', 'GLSurfaceView')]
    require(len(surfaces) == 1 and surfaces[0].tag.split('.')[-1] == 'SurfaceView' and
            surfaces[0].get(ANDROID + 'id') == '@+id/surface_view_standard', 'Direct video surface changed')

    bridge, facade, native = read(BRIDGE), read(FACADE), read(CPP)
    require(f'package {OLD_PACKAGE}.player' in bridge, 'Legacy JNI class must remain compatible')
    require(f'import {OLD_PACKAGE}.player.DoviBridge as NativeBridge' in facade, 'JNI facade must preserve ABI')
    for symbol in ('nativeConvertDv7RpuToDv81', 'nativeIsConversionPathReady'):
        require(symbol in bridge and f'Java_top_rootu_dddplayer_player_DoviBridge_{symbol}' in native,
                f'JNI symbol mismatch: {symbol}')

    # Только пути и номера строк: содержимое конфигурации не попадает в отчёт.
    for path in paths:
        if LEGACY.search(path):
            legacy_paths.append(path)
        file = root / path
        if file.suffix.lower() in BINARY_SUFFIXES:
            skipped_binary.append(path)
            continue
        try:
            if file.is_symlink():
                raise OSError('symlink')
            content = file.read_text(encoding='utf-8')
            if '\0' in content:
                raise UnicodeError('binary')
        except (OSError, UnicodeError):
            unscanned.append(path)
            continue
        if path.startswith('app/src/main/') and file.suffix in ('.kt', '.java'):
            if DECLARATION.search(content) and path not in (BRIDGE, FACADE):
                errors.append(f'Unexpected legacy namespace declaration: {path}')
        for number, line in enumerate(content.splitlines(), 1):
            if LEGACY.search(line):
                legacy.append((path, number))
            if GL.search(line):
                graphics.append((path, number))
    return dict(errors=errors, legacy=legacy, legacy_paths=legacy_paths, graphics=graphics,
                unscanned=unscanned, skipped_binary=skipped_binary)


def report(result):
    print('# Luna identity and legacy audit')
    print('\nStatic identity checks: ' + ('FAILED' if result['errors'] else 'PASS'))
    for error in result['errors']:
        print(f'- {error}')
    for key, title in (('legacy', 'Legacy references (review, not automatic removal)'),
                       ('graphics', 'Graphics API references (review, not proof of dependency)')):
        print(f'\n## {title}')
        if not result[key]:
            print('None.')
        for path, number in result[key]:
            print(f'- {path}:{number}')
    print('\n## Legacy file paths (review, not automatic removal)')
    for path in result['legacy_paths']:
        print(f'- {path}')
    if not result['legacy_paths']:
        print('None.')
    print(f"\nBinary files excluded from text scan: {len(result['skipped_binary'])}")
    print('\n## Unscanned text')
    for path in result['unscanned']:
        print(f'- {path}')
    if not result['unscanned']:
        print('None.')
    print('\nBinary AARs, merged manifest and device capabilities require separate verification.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=Path(__file__).resolve().parents[1])
    root = parser.parse_args().root.resolve()
    result = audit(root, repo_files(root))
    report(result)
    return 1 if result['errors'] or result['unscanned'] else 0


if __name__ == '__main__':
    raise SystemExit(main())
),
    CPP: re.compile(r'^\s*(?:extern "C" JNIEXPORT jint JNICALL )?Java_top_rootu_dddplayer_player_DoviBridge_native(?:ConvertDv7RpuToDv81|IsConversionPathReady|GetBridgeVersion)\('),
    'app/src/main/java/com/lunaplayer/data/AppDatabase.kt':
        re.compile(r'^\s*AppDatabase::class\.java, "ddd_player_db"\s*
    errors, legacy, graphics, unscanned = [], [], [], []
    legacy_paths, skipped_binary = [], []

    def require(condition, message):
        if not condition:
            errors.append(message)

    def read(path):
        try:
            file = root / path
            if file.is_symlink():
                raise OSError('symlink')
            return file.read_text(encoding='utf-8')
        except (OSError, UnicodeError):
            errors.append(f'Cannot read {path}')
            return ''

    def xml(path):
        try:
            return ET.fromstring(read(path))
        except ET.ParseError:
            errors.append(f'Invalid XML: {path}')
            return ET.Element('invalid')

    def assigned(content, key, value):
        return bool(re.search(r'(?m)^\s*' + re.escape(key) + r'\s*=\s*"' + re.escape(value) + r'"\s*$', content))

    build = read('app/build.gradle.kts')
    require(assigned(build, 'namespace', NAMESPACE), 'Unexpected app namespace')
    require(assigned(build, 'applicationId', APP_ID), 'Unexpected applicationId')
    require(assigned(read('settings.gradle.kts'), 'rootProject.name', 'Luna Player'), 'Unexpected project name')

    app = xml('app/src/main/AndroidManifest.xml').find('application')
    require(app is not None, 'Missing manifest application')
    if app is not None:
        require(app.get(ANDROID + 'name') == NAMESPACE + '.App', 'Unexpected application class')
        require(app.get(ANDROID + 'label') == '@string/app_name', 'Unexpected application label')
        for component in app:
            if component.tag in ('activity', 'activity-alias', 'service', 'receiver', 'provider'):
                for key in ('name', 'targetActivity'):
                    require(not component.get(ANDROID + key, '').startswith(OLD_PACKAGE),
                            'Legacy manifest component')
        activities = {a.get(ANDROID + 'name'): a for a in app.findall('activity')}
        player = activities.get(NAMESPACE + '.ui.PlayerActivity')
        browser = activities.get(NAMESPACE + '.ui.FileBrowserActivity')
        require(player is not None and player.get(ANDROID + 'exported') == 'true', 'Missing external player entry point')
        require(player is not None and player.get(ANDROID + 'supportsPictureInPicture') == 'true', 'Missing PiP declaration')
        if player is not None:
            require(any(f.find('data') is None and
                        any(a.get(ANDROID + 'name') == 'android.intent.action.VIEW' for a in f.findall('action')) and
                        any(c.get(ANDROID + 'name') == 'android.intent.category.DEFAULT' for c in f.findall('category'))
                        for f in player.findall('intent-filter')), 'Missing URI-free Just+ VIEW entry point')
        require(browser is not None and browser.get(ANDROID + 'exported') == 'true', 'Missing library entry point')
        if browser is not None:
            categories = {c.get(ANDROID + 'name') for f in browser.findall('intent-filter') for c in f.findall('category')}
            require({'android.intent.category.LAUNCHER', 'android.intent.category.LEANBACK_LAUNCHER'} <= categories,
                    'Missing mobile or TV launcher')
        require(any(p.get(ANDROID + 'authorities') == '\x24{applicationId}.provider' for p in app.findall('provider')),
                'Unexpected FileProvider authority')

    for locale in LOCALES:
        labels = xml(f'app/src/main/res/{locale}/strings.xml').findall("string[@name='app_name']")
        require(len(labels) == 1 and labels[0].text == 'Luna Player', f'Unexpected app name: {locale}')

    layout = xml('app/src/main/res/layout/player_fragment.xml')
    surfaces = [node for node in layout.iter() if node.tag.split('.')[-1] in ('SurfaceView', 'TextureView', 'GLSurfaceView')]
    require(len(surfaces) == 1 and surfaces[0].tag.split('.')[-1] == 'SurfaceView' and
            surfaces[0].get(ANDROID + 'id') == '@+id/surface_view_standard', 'Direct video surface changed')

    bridge, facade, native = read(BRIDGE), read(FACADE), read(CPP)
    require(f'package {OLD_PACKAGE}.player' in bridge, 'Legacy JNI class must remain compatible')
    require(f'import {OLD_PACKAGE}.player.DoviBridge as NativeBridge' in facade, 'JNI facade must preserve ABI')
    for symbol in ('nativeConvertDv7RpuToDv81', 'nativeIsConversionPathReady'):
        require(symbol in bridge and f'Java_top_rootu_dddplayer_player_DoviBridge_{symbol}' in native,
                f'JNI symbol mismatch: {symbol}')

    # Только пути и номера строк: содержимое конфигурации не попадает в отчёт.
    for path in paths:
        if LEGACY.search(path):
            legacy_paths.append(path)
        file = root / path
        if file.suffix.lower() in BINARY_SUFFIXES:
            skipped_binary.append(path)
            continue
        try:
            if file.is_symlink():
                raise OSError('symlink')
            content = file.read_text(encoding='utf-8')
            if '\0' in content:
                raise UnicodeError('binary')
        except (OSError, UnicodeError):
            unscanned.append(path)
            continue
        if path.startswith('app/src/main/') and file.suffix in ('.kt', '.java'):
            if DECLARATION.search(content) and path not in (BRIDGE, FACADE):
                errors.append(f'Unexpected legacy namespace declaration: {path}')
        for number, line in enumerate(content.splitlines(), 1):
            if LEGACY.search(line):
                legacy.append((path, number))
            if GL.search(line):
                graphics.append((path, number))
    return dict(errors=errors, legacy=legacy, legacy_paths=legacy_paths, graphics=graphics,
                unscanned=unscanned, skipped_binary=skipped_binary)


def report(result):
    print('# Luna identity and legacy audit')
    print('\nStatic identity checks: ' + ('FAILED' if result['errors'] else 'PASS'))
    for error in result['errors']:
        print(f'- {error}')
    for key, title in (('legacy', 'Legacy references (review, not automatic removal)'),
                       ('graphics', 'Graphics API references (review, not proof of dependency)')):
        print(f'\n## {title}')
        if not result[key]:
            print('None.')
        for path, number in result[key]:
            print(f'- {path}:{number}')
    print('\n## Legacy file paths (review, not automatic removal)')
    for path in result['legacy_paths']:
        print(f'- {path}')
    if not result['legacy_paths']:
        print('None.')
    print(f"\nBinary files excluded from text scan: {len(result['skipped_binary'])}")
    print('\n## Unscanned text')
    for path in result['unscanned']:
        print(f'- {path}')
    if not result['unscanned']:
        print('None.')
    print('\nBinary AARs, merged manifest and device capabilities require separate verification.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=Path(__file__).resolve().parents[1])
    root = parser.parse_args().root.resolve()
    result = audit(root, repo_files(root))
    report(result)
    return 1 if result['errors'] or result['unscanned'] else 0


if __name__ == '__main__':
    raise SystemExit(main())
),
    'app/src/main/java/com/lunaplayer/ui/PlayerActivity.kt':
        re.compile(r'^\s*val resultIntent = Intent\("top\.rootu\.dddplayer\.intent\.result\.VIEW"\)\s*
    errors, legacy, graphics, unscanned = [], [], [], []
    legacy_paths, skipped_binary = [], []

    def require(condition, message):
        if not condition:
            errors.append(message)

    def read(path):
        try:
            file = root / path
            if file.is_symlink():
                raise OSError('symlink')
            return file.read_text(encoding='utf-8')
        except (OSError, UnicodeError):
            errors.append(f'Cannot read {path}')
            return ''

    def xml(path):
        try:
            return ET.fromstring(read(path))
        except ET.ParseError:
            errors.append(f'Invalid XML: {path}')
            return ET.Element('invalid')

    def assigned(content, key, value):
        return bool(re.search(r'(?m)^\s*' + re.escape(key) + r'\s*=\s*"' + re.escape(value) + r'"\s*$', content))

    build = read('app/build.gradle.kts')
    require(assigned(build, 'namespace', NAMESPACE), 'Unexpected app namespace')
    require(assigned(build, 'applicationId', APP_ID), 'Unexpected applicationId')
    require(assigned(read('settings.gradle.kts'), 'rootProject.name', 'Luna Player'), 'Unexpected project name')

    app = xml('app/src/main/AndroidManifest.xml').find('application')
    require(app is not None, 'Missing manifest application')
    if app is not None:
        require(app.get(ANDROID + 'name') == NAMESPACE + '.App', 'Unexpected application class')
        require(app.get(ANDROID + 'label') == '@string/app_name', 'Unexpected application label')
        for component in app:
            if component.tag in ('activity', 'activity-alias', 'service', 'receiver', 'provider'):
                for key in ('name', 'targetActivity'):
                    require(not component.get(ANDROID + key, '').startswith(OLD_PACKAGE),
                            'Legacy manifest component')
        activities = {a.get(ANDROID + 'name'): a for a in app.findall('activity')}
        player = activities.get(NAMESPACE + '.ui.PlayerActivity')
        browser = activities.get(NAMESPACE + '.ui.FileBrowserActivity')
        require(player is not None and player.get(ANDROID + 'exported') == 'true', 'Missing external player entry point')
        require(player is not None and player.get(ANDROID + 'supportsPictureInPicture') == 'true', 'Missing PiP declaration')
        if player is not None:
            require(any(f.find('data') is None and
                        any(a.get(ANDROID + 'name') == 'android.intent.action.VIEW' for a in f.findall('action')) and
                        any(c.get(ANDROID + 'name') == 'android.intent.category.DEFAULT' for c in f.findall('category'))
                        for f in player.findall('intent-filter')), 'Missing URI-free Just+ VIEW entry point')
        require(browser is not None and browser.get(ANDROID + 'exported') == 'true', 'Missing library entry point')
        if browser is not None:
            categories = {c.get(ANDROID + 'name') for f in browser.findall('intent-filter') for c in f.findall('category')}
            require({'android.intent.category.LAUNCHER', 'android.intent.category.LEANBACK_LAUNCHER'} <= categories,
                    'Missing mobile or TV launcher')
        require(any(p.get(ANDROID + 'authorities') == '\x24{applicationId}.provider' for p in app.findall('provider')),
                'Unexpected FileProvider authority')

    for locale in LOCALES:
        labels = xml(f'app/src/main/res/{locale}/strings.xml').findall("string[@name='app_name']")
        require(len(labels) == 1 and labels[0].text == 'Luna Player', f'Unexpected app name: {locale}')

    layout = xml('app/src/main/res/layout/player_fragment.xml')
    surfaces = [node for node in layout.iter() if node.tag.split('.')[-1] in ('SurfaceView', 'TextureView', 'GLSurfaceView')]
    require(len(surfaces) == 1 and surfaces[0].tag.split('.')[-1] == 'SurfaceView' and
            surfaces[0].get(ANDROID + 'id') == '@+id/surface_view_standard', 'Direct video surface changed')

    bridge, facade, native = read(BRIDGE), read(FACADE), read(CPP)
    require(f'package {OLD_PACKAGE}.player' in bridge, 'Legacy JNI class must remain compatible')
    require(f'import {OLD_PACKAGE}.player.DoviBridge as NativeBridge' in facade, 'JNI facade must preserve ABI')
    for symbol in ('nativeConvertDv7RpuToDv81', 'nativeIsConversionPathReady'):
        require(symbol in bridge and f'Java_top_rootu_dddplayer_player_DoviBridge_{symbol}' in native,
                f'JNI symbol mismatch: {symbol}')

    # Только пути и номера строк: содержимое конфигурации не попадает в отчёт.
    for path in paths:
        if LEGACY.search(path):
            legacy_paths.append(path)
        file = root / path
        if file.suffix.lower() in BINARY_SUFFIXES:
            skipped_binary.append(path)
            continue
        try:
            if file.is_symlink():
                raise OSError('symlink')
            content = file.read_text(encoding='utf-8')
            if '\0' in content:
                raise UnicodeError('binary')
        except (OSError, UnicodeError):
            unscanned.append(path)
            continue
        if path.startswith('app/src/main/') and file.suffix in ('.kt', '.java'):
            if DECLARATION.search(content) and path not in (BRIDGE, FACADE):
                errors.append(f'Unexpected legacy namespace declaration: {path}')
        for number, line in enumerate(content.splitlines(), 1):
            if LEGACY.search(line):
                legacy.append((path, number))
            if GL.search(line):
                graphics.append((path, number))
    return dict(errors=errors, legacy=legacy, legacy_paths=legacy_paths, graphics=graphics,
                unscanned=unscanned, skipped_binary=skipped_binary)


def report(result):
    print('# Luna identity and legacy audit')
    print('\nStatic identity checks: ' + ('FAILED' if result['errors'] else 'PASS'))
    for error in result['errors']:
        print(f'- {error}')
    for key, title in (('legacy', 'Legacy references (review, not automatic removal)'),
                       ('graphics', 'Graphics API references (review, not proof of dependency)')):
        print(f'\n## {title}')
        if not result[key]:
            print('None.')
        for path, number in result[key]:
            print(f'- {path}:{number}')
    print('\n## Legacy file paths (review, not automatic removal)')
    for path in result['legacy_paths']:
        print(f'- {path}')
    if not result['legacy_paths']:
        print('None.')
    print(f"\nBinary files excluded from text scan: {len(result['skipped_binary'])}")
    print('\n## Unscanned text')
    for path in result['unscanned']:
        print(f'- {path}')
    if not result['unscanned']:
        print('None.')
    print('\nBinary AARs, merged manifest and device capabilities require separate verification.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=Path(__file__).resolve().parents[1])
    root = parser.parse_args().root.resolve()
    result = audit(root, repo_files(root))
    report(result)
    return 1 if result['errors'] or result['unscanned'] else 0


if __name__ == '__main__':
    raise SystemExit(main())
),
    'app/src/main/java/com/lunaplayer/logic/OpenSourceLicenses.kt':
        re.compile(r'^\s*"Modified from DDD Video Player \(usmanec\): https://github\.com/usmanec/dddplayer\.'),
}


def shipping_path(path):
    return (path.startswith(('app/src/main/', 'dovi/src/main/', 'app/src/performance/'))
            or path in ('settings.gradle.kts', 'build.gradle.kts', 'app/build.gradle.kts',
                        'dovi/build.gradle.kts', 'gradle.properties', 'gradle/libs.versions.toml',
                        'app/proguard-rules.pro'))


def audit(root, paths):
    errors, legacy, graphics, unscanned = [], [], [], []
    legacy_paths, skipped_binary = [], []

    def require(condition, message):
        if not condition:
            errors.append(message)

    def read(path):
        try:
            file = root / path
            if file.is_symlink():
                raise OSError('symlink')
            return file.read_text(encoding='utf-8')
        except (OSError, UnicodeError):
            errors.append(f'Cannot read {path}')
            return ''

    def xml(path):
        try:
            return ET.fromstring(read(path))
        except ET.ParseError:
            errors.append(f'Invalid XML: {path}')
            return ET.Element('invalid')

    def assigned(content, key, value):
        return bool(re.search(r'(?m)^\s*' + re.escape(key) + r'\s*=\s*"' + re.escape(value) + r'"\s*$', content))

    build = read('app/build.gradle.kts')
    require(assigned(build, 'namespace', NAMESPACE), 'Unexpected app namespace')
    require(assigned(build, 'applicationId', APP_ID), 'Unexpected applicationId')
    require(assigned(read('settings.gradle.kts'), 'rootProject.name', 'Luna Player'), 'Unexpected project name')

    app = xml('app/src/main/AndroidManifest.xml').find('application')
    require(app is not None, 'Missing manifest application')
    if app is not None:
        require(app.get(ANDROID + 'name') == NAMESPACE + '.App', 'Unexpected application class')
        require(app.get(ANDROID + 'label') == '@string/app_name', 'Unexpected application label')
        for component in app:
            if component.tag in ('activity', 'activity-alias', 'service', 'receiver', 'provider'):
                for key in ('name', 'targetActivity'):
                    require(not component.get(ANDROID + key, '').startswith(OLD_PACKAGE),
                            'Legacy manifest component')
        activities = {a.get(ANDROID + 'name'): a for a in app.findall('activity')}
        player = activities.get(NAMESPACE + '.ui.PlayerActivity')
        browser = activities.get(NAMESPACE + '.ui.FileBrowserActivity')
        require(player is not None and player.get(ANDROID + 'exported') == 'true', 'Missing external player entry point')
        require(player is not None and player.get(ANDROID + 'supportsPictureInPicture') == 'true', 'Missing PiP declaration')
        if player is not None:
            require(any(f.find('data') is None and
                        any(a.get(ANDROID + 'name') == 'android.intent.action.VIEW' for a in f.findall('action')) and
                        any(c.get(ANDROID + 'name') == 'android.intent.category.DEFAULT' for c in f.findall('category'))
                        for f in player.findall('intent-filter')), 'Missing URI-free Just+ VIEW entry point')
        require(browser is not None and browser.get(ANDROID + 'exported') == 'true', 'Missing library entry point')
        if browser is not None:
            categories = {c.get(ANDROID + 'name') for f in browser.findall('intent-filter') for c in f.findall('category')}
            require({'android.intent.category.LAUNCHER', 'android.intent.category.LEANBACK_LAUNCHER'} <= categories,
                    'Missing mobile or TV launcher')
        require(any(p.get(ANDROID + 'authorities') == '\x24{applicationId}.provider' for p in app.findall('provider')),
                'Unexpected FileProvider authority')

    for locale in LOCALES:
        labels = xml(f'app/src/main/res/{locale}/strings.xml').findall("string[@name='app_name']")
        require(len(labels) == 1 and labels[0].text == 'Luna Player', f'Unexpected app name: {locale}')

    layout = xml('app/src/main/res/layout/player_fragment.xml')
    surfaces = [node for node in layout.iter() if node.tag.split('.')[-1] in ('SurfaceView', 'TextureView', 'GLSurfaceView')]
    require(len(surfaces) == 1 and surfaces[0].tag.split('.')[-1] == 'SurfaceView' and
            surfaces[0].get(ANDROID + 'id') == '@+id/surface_view_standard', 'Direct video surface changed')

    bridge, facade, native = read(BRIDGE), read(FACADE), read(CPP)
    require(f'package {OLD_PACKAGE}.player' in bridge, 'Legacy JNI class must remain compatible')
    require(f'import {OLD_PACKAGE}.player.DoviBridge as NativeBridge' in facade, 'JNI facade must preserve ABI')
    for symbol in ('nativeConvertDv7RpuToDv81', 'nativeIsConversionPathReady'):
        require(symbol in bridge and f'Java_top_rootu_dddplayer_player_DoviBridge_{symbol}' in native,
                f'JNI symbol mismatch: {symbol}')

    # Только пути и номера строк: содержимое конфигурации не попадает в отчёт.
    for path in paths:
        if LEGACY.search(path):
            legacy_paths.append(path)
        file = root / path
        if file.suffix.lower() in BINARY_SUFFIXES:
            skipped_binary.append(path)
            continue
        try:
            if file.is_symlink():
                raise OSError('symlink')
            content = file.read_text(encoding='utf-8')
            if '\0' in content:
                raise UnicodeError('binary')
        except (OSError, UnicodeError):
            unscanned.append(path)
            continue
        if path.startswith('app/src/main/') and file.suffix in ('.kt', '.java'):
            if DECLARATION.search(content) and path not in (BRIDGE, FACADE):
                errors.append(f'Unexpected legacy namespace declaration: {path}')
        for number, line in enumerate(content.splitlines(), 1):
            if LEGACY.search(line):
                legacy.append((path, number))
            if GL.search(line):
                graphics.append((path, number))
    return dict(errors=errors, legacy=legacy, legacy_paths=legacy_paths, graphics=graphics,
                unscanned=unscanned, skipped_binary=skipped_binary)


def report(result):
    print('# Luna identity and legacy audit')
    print('\nStatic identity checks: ' + ('FAILED' if result['errors'] else 'PASS'))
    for error in result['errors']:
        print(f'- {error}')
    for key, title in (('legacy', 'Legacy references (review, not automatic removal)'),
                       ('graphics', 'Graphics API references (review, not proof of dependency)')):
        print(f'\n## {title}')
        if not result[key]:
            print('None.')
        for path, number in result[key]:
            print(f'- {path}:{number}')
    print('\n## Legacy file paths (review, not automatic removal)')
    for path in result['legacy_paths']:
        print(f'- {path}')
    if not result['legacy_paths']:
        print('None.')
    print(f"\nBinary files excluded from text scan: {len(result['skipped_binary'])}")
    print('\n## Unscanned text')
    for path in result['unscanned']:
        print(f'- {path}')
    if not result['unscanned']:
        print('None.')
    print('\nBinary AARs, merged manifest and device capabilities require separate verification.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=Path(__file__).resolve().parents[1])
    root = parser.parse_args().root.resolve()
    result = audit(root, repo_files(root))
    report(result)
    return 1 if result['errors'] or result['unscanned'] else 0


if __name__ == '__main__':
    raise SystemExit(main())
