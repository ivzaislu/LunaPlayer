import tempfile
import unittest
from pathlib import Path

from audit_values import audit


class ValuesAuditTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.paths = []

    def put(self, path, text):
        file = self.root / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(text, encoding='utf-8')
        self.paths.append(path)

    def test_explicit_and_implicit_style_inheritance(self):
        self.put('app/src/main/res/values/styles.xml', '''<resources>
            <style name="Root"/>
            <style name="Root.Child"/>
            <style name="Other" parent="Root.Child"/>
            <style name="Unused" parent=""/>
        </resources>''')
        self.put('app/src/main/java/Test.kt', 'R.style.Other')
        result = audit(self.root, self.paths)
        self.assertEqual([('style', 'Unused')], result[2])

    def test_generated_style_identifier_and_color_alias(self):
        self.put('app/src/main/res/values/styles.xml', '''<resources>
            <style name="Fancy.Dialog" parent=""/>
            <color name="base_color">#123456</color>
            <color name="alias_color">@color/base_color</color>
            <color name="unused_color">#ffffff</color>
        </resources>''')
        self.put('app/src/main/java/Test.kt', 'R.style.Fancy_Dialog; R.color.alias_color')
        self.assertEqual([('color', 'unused_color')], audit(self.root, self.paths)[2])

    def test_all_locale_definitions_and_resource_qualifiers(self):
        for folder in ('values', 'values-ru', 'values-w720dp'):
            self.put(f'app/src/main/res/{folder}/example.xml', '''<resources>
                <string name="used_message">Hello</string>
                <string name="old_message">Old</string>
                <style name="PageStyle" parent=""/>
            </resources>''')
        self.put('app/src/main/res/layout/view.xml', '<View text="@string/used_message" style="@style/PageStyle"/>')
        defs, _, candidates, _, _ = audit(self.root, self.paths)
        self.assertEqual([('string', 'old_message')], candidates)
        self.assertEqual(3, len(defs[('string', 'old_message')]))

    def test_color_selector_and_dynamic_access(self):
        self.put('app/src/main/res/color/unused_selector.xml', '<selector/>')
        self.put('app/src/main/java/Test.kt', 'resources.getIdentifier(name, "color", packageName)')
        result = audit(self.root, self.paths)
        self.assertEqual([('color', 'unused_selector')], result[2])
        self.assertEqual(['app/src/main/java/Test.kt'], result[4])

    def test_invalid_values_xml_is_reported(self):
        path = 'app/src/main/res/values/broken.xml'
        self.put(path, '<resources>')
        self.assertEqual([path], audit(self.root, self.paths)[3])


if __name__ == '__main__':
    unittest.main()
