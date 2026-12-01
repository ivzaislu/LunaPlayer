import unittest
import xml.etree.ElementTree as ET

from audit_apk import audit, ABIS, ARM, DECODERS


MANIFEST = '''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.justplus.player.luna">
    <uses-sdk android:minSdkVersion="23" android:targetSdkVersion="34"/>
    <uses-feature android:name="android.hardware.touchscreen" android:required="false"/>
    <uses-feature android:name="android.software.leanback" android:required="false"/>
    <uses-feature android:glEsVersion="0x00020000" android:required="true"/>
    <uses-permission android:name="android.permission.INTERNET"/>
    <uses-permission android:name="android.permission.CHANGE_WIFI_MULTICAST_STATE"/>
    <uses-permission android:name="android.permission.READ_MEDIA_VIDEO"/>
    <uses-permission android:name="android.permission.READ_MEDIA_AUDIO"/>
    <uses-permission android:name="android.permission.MANAGE_EXTERNAL_STORAGE"/>
    <application android:name="com.lunaplayer.App">
        <activity android:name="com.lunaplayer.ui.PlayerActivity" android:exported="true"
                  android:taskAffinity="com.justplus.player.luna.player" android:supportsPictureInPicture="true">
            <intent-filter><action android:name="android.intent.action.VIEW"/><category android:name="android.intent.category.DEFAULT"/></intent-filter>
        </activity>
        <activity android:name="com.lunaplayer.ui.FileBrowserActivity" android:exported="true">
            <intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter>
            <intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LEANBACK_LAUNCHER"/></intent-filter>
        </activity>
        <provider android:authorities="com.justplus.player.luna.provider" android:exported="false" android:grantUriPermissions="true"/>
    </application>
</manifest>'''


class ApkAuditTest(unittest.TestCase):
    def setUp(self):
        self.entries = [f'lib/{abi}/{name}' for abi in ABIS for name in DECODERS]
        self.entries += [f'lib/{abi}/libdovi_bridge.so' for abi in ARM]

    def test_baseline_reports_gl_without_removing_it(self):
        result = audit(ET.fromstring(MANIFEST), self.entries)
        self.assertEqual([], result['errors'])
        self.assertIn(('OpenGL ES 0x00020000', 'true'), result['features'])

    def test_missing_native_library_fails(self):
        self.entries.remove('lib/x86/libdav1dJNI.so')
        self.entries.remove('lib/arm64-v8a/libdovi_bridge.so')
        errors = audit(ET.fromstring(MANIFEST), self.entries)['errors']
        self.assertIn('Missing x86/libdav1dJNI.so', errors)
        self.assertIn('Missing arm64-v8a/libdovi_bridge.so', errors)

    def test_required_touchscreen_and_wrong_id_fail(self):
        manifest = MANIFEST.replace('package="com.justplus.player.luna"', 'package="old.player"')
        manifest = manifest.replace('android.hardware.touchscreen" android:required="false"',
                                    'android.hardware.touchscreen" android:required="true"')
        errors = audit(ET.fromstring(manifest), self.entries)['errors']
        self.assertIn('Unexpected APK package', errors)
        self.assertIn('Unexpected required feature: android.hardware.touchscreen', errors)

    def test_missing_justplus_and_tv_entry_fail(self):
        manifest = MANIFEST.replace('android.intent.action.VIEW', 'other.action')
        manifest = manifest.replace('android.intent.category.LEANBACK_LAUNCHER', 'other.category')
        errors = audit(ET.fromstring(manifest), self.entries)['errors']
        self.assertIn('Missing URI-free Just+ filter', errors)
        self.assertIn('Missing mobile or Android TV launcher', errors)

    def test_file_provider_and_pip_contract_fail(self):
        manifest = MANIFEST.replace('android:grantUriPermissions="true"', 'android:grantUriPermissions="false"')
        manifest = manifest.replace('android:supportsPictureInPicture="true"', 'android:supportsPictureInPicture="false"')
        errors = audit(ET.fromstring(manifest), self.entries)['errors']
        self.assertIn('Unexpected FileProvider contract', errors)
        self.assertIn('Missing PiP', errors)


if __name__ == '__main__':
    unittest.main()
