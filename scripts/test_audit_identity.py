import tempfile
import unittest
from pathlib import Path

from audit_identity import audit, LOCALES, BRIDGE, CPP, OLD_APP_ID, OLD_REPORT_ACTION, REPORT_SESSION


class IdentityAuditTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.write('app/build.gradle.kts', 'namespace = "com.lunaplayer"\napplicationId = "com.luna.player"\n')
        self.write('settings.gradle.kts', 'rootProject.name = "Luna Player"\n')
        self.write(REPORT_SESSION, 'const val ACTION = "com.luna.player.result"\n')
        self.write('app/src/main/AndroidManifest.xml', '''
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-feature android:glEsVersion="0x00020000" android:required="true"/>
    <application android:name="com.lunaplayer.App" android:label="@string/app_name">
        <activity android:name="com.lunaplayer.ui.PlayerActivity" android:exported="true" android:supportsPictureInPicture="true">
            <intent-filter><action android:name="android.intent.action.VIEW"/><category android:name="android.intent.category.DEFAULT"/></intent-filter>
        </activity>
        <activity android:name="com.lunaplayer.ui.FileBrowserActivity" android:exported="true">
            <intent-filter><category android:name="android.intent.category.LAUNCHER"/></intent-filter>
            <intent-filter><category android:name="android.intent.category.LEANBACK_LAUNCHER"/></intent-filter>
        </activity>
        <provider android:name="androidx.core.content.FileProvider" android:authorities="&#36;{applicationId}.provider"/>
    </application>
</manifest>''')
        for locale in LOCALES:
            self.write(f'app/src/main/res/{locale}/strings.xml', '<resources><string name="app_name">Luna Player</string></resources>')
        self.write('app/src/main/res/layout/player_fragment.xml', '<FrameLayout xmlns:android="http://schemas.android.com/apk/res/android"><SurfaceView android:id="@+id/surface_view_standard"/></FrameLayout>')
        self.write(BRIDGE, 'package com.lunaplayer.player\nnativeConvertDv7RpuToDv81\nnativeIsConversionPathReady\n')
        self.write(CPP, 'Java_com_lunaplayer_player_DoviBridge_nativeConvertDv7RpuToDv81()\nJava_com_lunaplayer_player_DoviBridge_nativeIsConversionPathReady()\nJava_com_lunaplayer_player_DoviBridge_nativeGetBridgeVersion()\n')

    def write(self, path, text):
        target = self.root / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding='utf-8')

    def run_audit(self):
        return audit(self.root, sorted(str(p.relative_to(self.root)) for p in self.root.rglob('*') if p.is_file()))

    def test_baseline_uses_luna_jni_and_reports_gl(self):
        self.write('README.md', 'Derived from DDD Video Player (GPLv3)')
        result = self.run_audit()
        self.assertEqual([], result['errors'])
        self.assertFalse(any(p in (BRIDGE, CPP) for p, _ in result['legacy']))
        self.assertTrue(any(p == 'README.md' for p, _ in result['legacy']))
        self.assertTrue(any(p.endswith('AndroidManifest.xml') for p, _ in result['graphics']))

    def test_inventory_includes_tests_configuration_notices_and_paths(self):
        for path in ('app/src/test/java/Legacy.kt', 'NOTICES.md', 'gradle.properties', 'scripts/example.py'):
            self.write(path, 'DDD Video Player')
        self.write('docs/dddplayer-history.md', 'Historical notes')
        self.write('app/libs/example.aar', 'DDDPlayer')
        result = self.run_audit()
        found = {path for path, _ in result['legacy']}
        self.assertTrue({'app/src/test/java/Legacy.kt', 'NOTICES.md', 'gradle.properties',
                         'scripts/example.py'} <= found)
        self.assertNotIn('app/libs/example.aar', found)
        self.assertIn('app/libs/example.aar', result['skipped_binary'])
        self.assertIn('docs/dddplayer-history.md', result['legacy_paths'])
        self.assertNotIn(BRIDGE, result['legacy_paths'])

    def test_old_application_id_and_localized_label_fail(self):
        self.write('app/build.gradle.kts', 'namespace = "com.lunaplayer"\napplicationId = "top.rootu.dddplayer"\n')
        self.write('app/src/main/res/values-ru/strings.xml', '<resources><string name="app_name">DDDPlayer</string></resources>')
        errors = self.run_audit()['errors']
        self.assertIn('Unexpected applicationId', errors)
        self.assertIn('Unexpected app name: values-ru', errors)

    def test_retired_application_id_is_rejected_but_luna_report_is_allowed(self):
        old_doc = 'docs/old.md'
        self.write(old_doc, OLD_APP_ID)
        old_path = f'docs/{OLD_APP_ID}.md'
        self.write(old_path, 'Old path')
        player = 'app/src/main/java/com/lunaplayer/Old.kt'
        self.write(player, f'val action = "{OLD_APP_ID}.intent.result.VIEW"')
        external = 'app/src/main/java/com/lunaplayer/External.kt'
        self.write(external, 'val action = "com.luna.player.result"')
        errors = self.run_audit()['errors']
        self.assertIn(f'Retired applicationId reference: {old_doc}:1', errors)
        self.assertIn(f'Retired applicationId in path: {old_path}', errors)
        self.assertIn(f'Retired applicationId reference: {player}:1', errors)
        self.assertFalse(any(external in error for error in errors))

    def test_retired_report_action_is_rejected(self):
        self.write(REPORT_SESSION, f'const val ACTION = "{OLD_REPORT_ACTION}"')
        errors = self.run_audit()['errors']
        self.assertIn('Unexpected session result action', errors)
        self.assertIn(f'Retired report action reference: {REPORT_SESSION}:1', errors)

    def test_extra_legacy_import_fails(self):
        path = 'app/src/main/java/com/lunaplayer/Old.kt'
        self.write(path, 'package com.lunaplayer\nimport top.rootu.dddplayer.player.DoviBridge\n')
        self.assertIn(f'Unexpected legacy namespace declaration: {path}', self.run_audit()['errors'])

    def test_shipping_references_allow_only_attribution(self):
        db = 'app/src/main/java/com/lunaplayer/data/AppDatabase.kt'
        player = 'app/src/main/java/com/lunaplayer/ui/PlayerActivity.kt'
        legal = 'app/src/main/java/com/lunaplayer/logic/OpenSourceLicenses.kt'
        self.write(db, 'AppDatabase::class.java, "luna_player_db"')
        self.write(player, 'val resultIntent = Intent("com.luna.player.intent.result.VIEW")')
        self.write(legal, '"Modified from DDD Video Player (usmanec): https://github.com/usmanec/dddplayer.")')
        result = self.run_audit()
        self.assertEqual([], result['errors'])
        self.assertEqual({legal}, {path for path, _ in result['approved_runtime']})
        self.assertEqual([], result['unexpected_runtime'])

    def test_old_database_and_result_action_are_not_allowed(self):
        db = 'app/src/main/java/com/lunaplayer/data/AppDatabase.kt'
        player = 'app/src/main/java/com/lunaplayer/ui/PlayerActivity.kt'
        self.write(db, 'AppDatabase::class.java, "ddd_player_db"')
        self.write(player, 'val resultIntent = Intent("top.rootu.dddplayer.intent.result.VIEW")')
        result = self.run_audit()
        self.assertEqual({db, player}, {path for path, _ in result['unexpected_runtime']})

    def test_legacy_branding_in_shipping_code_resources_and_paths_fails(self):
        paths = ('app/src/main/java/com/lunaplayer/Old.kt',
                 'app/src/main/res/values/legacy.xml',
                 'app/src/main/java/com/lunaplayer/dddplayer/Old.kt')
        for path in paths:
            self.write(path, 'DDDPlayer')
        result = self.run_audit()
        self.assertEqual(set(paths), {path for path, _ in result['unexpected_runtime']})
        self.assertIn(f'Unexpected legacy shipping path: {paths[2]}', result['errors'])
        for path in paths:
            self.assertIn(f'Unexpected legacy shipping reference: {path}:1', result['errors'])

    def test_old_jni_names_are_rejected(self):
        old = 'app/src/main/java/top/rootu/dddplayer/player/DoviBridge.kt'
        self.write(old, 'package top.rootu.dddplayer.player')
        self.write(CPP, 'Java_top_rootu_dddplayer_player_DoviBridge_nativeConvertDv7RpuToDv81()')
        errors = self.run_audit()['errors']
        self.assertIn(f'Unexpected legacy shipping path: {old}', errors)
        self.assertIn('JNI symbol mismatch: nativeConvertDv7RpuToDv81', errors)
        self.assertIn(f'Unexpected legacy shipping reference: {CPP}:1', errors)

    def test_surface_and_jni_mismatch_fail(self):
        self.write('app/src/main/res/layout/player_fragment.xml', '<TextureView xmlns:android="http://schemas.android.com/apk/res/android" android:id="@+id/surface_view_standard"/>')
        self.write(CPP, '')
        errors = self.run_audit()['errors']
        self.assertIn('Direct video surface changed', errors)
        self.assertIn('JNI symbol mismatch: nativeConvertDv7RpuToDv81', errors)

    def test_missing_justplus_filter_fails(self):
        path = 'app/src/main/AndroidManifest.xml'
        content = (self.root / path).read_text(encoding='utf-8')
        self.write(path, content.replace('android.intent.action.VIEW', 'android.intent.action.MAIN'))
        self.assertIn('Missing URI-free Just+ VIEW entry point', self.run_audit()['errors'])


if __name__ == '__main__':
    unittest.main()
