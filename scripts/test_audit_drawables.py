import tempfile
import unittest
from pathlib import Path

from audit_drawables import audit


class DrawableAuditTest(unittest.TestCase):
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

    def test_literal_xml_and_kotlin_references(self):
        for name in ('example_unused', 'example_used', 'example_nested', 'example_literal'):
            self.put(f'app/src/main/res/drawable/{name}.xml', '<shape/>')
        self.put('app/src/main/res/layout/view.xml', '<View background="@drawable/example_used"/>')
        self.put('app/src/main/java/Test.kt', 'R.drawable.example_nested\n"example_literal"\nR.drawable.example_unused_suffix')
        result = audit(self.root, self.paths)
        self.assertEqual(['example_unused'], result['candidates'])
        self.assertTrue(result['refs']['example_used'])
        self.assertTrue(result['refs']['example_nested'])
        self.assertTrue(result['refs']['example_literal'])

    def test_qualified_resources_are_not_candidates(self):
        for folder in ('drawable', 'drawable-night'):
            self.put(f'app/src/main/res/{folder}/example_variant.xml', '<shape/>')
        self.assertEqual([], audit(self.root, self.paths)['candidates'])

    def test_dynamic_access_is_reported(self):
        self.put('app/src/main/java/Test.kt', 'resources.getIdentifier(name, "drawable", packageName)')
        self.assertEqual(self.paths, audit(self.root, self.paths)['dynamic'])

    def test_unreadable_source_is_reported(self):
        self.put('app/src/main/java/Test.kt', '\0')
        self.assertEqual(self.paths, audit(self.root, self.paths)['unreadable'])


if __name__ == '__main__':
    unittest.main()
