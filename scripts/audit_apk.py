#!/usr/bin/env python3
"""Проверка итогового APK: декодированный манифест и наличие нативных библиотек."""
import argparse
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

from audit_identity import ANDROID, APP_ID, NAMESPACE

ABIS = ('armeabi-v7a', 'arm64-v8a', 'x86', 'x86_64')
DECODERS = ('libffmpegJNI.so', 'libdav1dJNI.so')
ARM = ('armeabi-v7a', 'arm64-v8a')


def audit(manifest, entries):
    errors = []

    def require(condition, message):
        if not condition:
            errors.append(message)

    require(manifest.tag == 'manifest' and manifest.get('package') == APP_ID, 'Unexpected APK package')
    sdk = manifest.find('uses-sdk')
    require(sdk is not None and sdk.get(ANDROID + 'minSdkVersion') == '23', 'Unexpected minSdk')
    require(sdk is not None and sdk.get(ANDROID + 'targetSdkVersion') == '34', 'Unexpected targetSdk')
    features = [(f.get(ANDROID + 'name') or ('OpenGL ES ' + f.get(ANDROID + 'glEsVersion', '?')),
                 f.get(ANDROID + 'required', 'true')) for f in manifest.findall('uses-feature')]
    for feature in ('android.hardware.touchscreen', 'android.software.leanback'):
        require(any(name == feature and required == 'false' for name, required in features)
                and not any(name == feature and required != 'false' for name, required in features),
                f'Unexpected required feature: {feature}')
    permissions = sorted({p.get(ANDROID + 'name', '') for p in manifest.findall('uses-permission')})
    for permission in ('INTERNET', 'CHANGE_WIFI_MULTICAST_STATE', 'READ_MEDIA_VIDEO', 'READ_MEDIA_AUDIO',
                       'MANAGE_EXTERNAL_STORAGE'):
        require('android.permission.' + permission in permissions, f'Missing permission: {permission}')
    app = manifest.find('application')
    require(app is not None, 'Missing APK application')
    if app is not None:
        require(app.get(ANDROID + 'name') == NAMESPACE + '.App', 'Unexpected APK application class')
        activities = {a.get(ANDROID + 'name'): a for a in app.findall('activity')}
        player = activities.get(NAMESPACE + '.ui.PlayerActivity')
        browser = activities.get(NAMESPACE + '.ui.FileBrowserActivity')
        require(player is not None and player.get(ANDROID + 'exported') == 'true', 'Missing external player')
        if player is not None:
            require(player.get(ANDROID + 'supportsPictureInPicture') == 'true', 'Missing PiP')
            require(player.get(ANDROID + 'taskAffinity') == APP_ID + '.player', 'Unexpected player task affinity')
            require(any(f.find('data') is None and
                        any(a.get(ANDROID + 'name') == 'android.intent.action.VIEW' for a in f.findall('action')) and
                        any(c.get(ANDROID + 'name') == 'android.intent.category.DEFAULT' for c in f.findall('category'))
                        for f in player.findall('intent-filter')), 'Missing URI-free Just+ filter')
        require(browser is not None and browser.get(ANDROID + 'exported') == 'true', 'Missing library activity')
        if browser is not None:
            launchers = {c.get(ANDROID + 'name') for f in browser.findall('intent-filter')
                         if any(a.get(ANDROID + 'name') == 'android.intent.action.MAIN' for a in f.findall('action'))
                         for c in f.findall('category')}
            require({'android.intent.category.LAUNCHER', 'android.intent.category.LEANBACK_LAUNCHER'} <= launchers,
                    'Missing mobile or Android TV launcher')
        require(any(p.get(ANDROID + 'authorities') == APP_ID + '.provider'
                    and p.get(ANDROID + 'exported') == 'false'
                    and p.get(ANDROID + 'grantUriPermissions') == 'true'
                    for p in app.findall('provider')), 'Unexpected FileProvider contract')
    libraries = {abi: sorted(p.rsplit('/', 1)[-1] for p in entries
                             if p.startswith(f'lib/{abi}/') and p.endswith('.so')) for abi in ABIS}
    for abi in ABIS:
        for decoder in DECODERS:
            require(decoder in libraries[abi], f'Missing {abi}/{decoder}')
    for abi in ARM:
        require('libdovi_bridge.so' in libraries[abi], f'Missing {abi}/libdovi_bridge.so')
    return dict(errors=errors, features=features, permissions=permissions, libraries=libraries,
                package=manifest.get('package', '?'), min_sdk=sdk.get(ANDROID + 'minSdkVersion', '?') if sdk is not None else '?',
                target_sdk=sdk.get(ANDROID + 'targetSdkVersion', '?') if sdk is not None else '?')


def report(result):
    print('# Luna packaged APK audit')
    print('\nResult: ' + ('FAILED' if result['errors'] else 'PASS'))
    for error in result['errors']:
        print(f'- {error}')
    print(f"\nPackage: {result['package']}; minSdk: {result['min_sdk']}; targetSdk: {result['target_sdk']}")
    print('\n## Manifest features')
    for name, required in result['features']:
        print(f'- {name}: required={required}')
    print('\n## Permissions')
    for permission in result['permissions']:
        print(f'- {permission}')
    print('\n## Native libraries')
    for abi, libraries in result['libraries'].items():
        print(f'- {abi}: ' + ', '.join(libraries))
    print('\nPresence is not a runtime decoder test. Graphics requirements are reported, not automatically removed.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--manifest', type=Path, required=True)
    args = parser.parse_args()
    with zipfile.ZipFile(args.apk) as archive:
        result = audit(ET.parse(args.manifest).getroot(), archive.namelist())
    report(result)
    return 1 if result['errors'] else 0


if __name__ == '__main__':
    raise SystemExit(main())
