import json
from pathlib import Path
import os
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import quick_deploy
from quick_deploy import NeedsApk, TREES

APP = 'com/droiddeck/launcher/'


class QuickDeployTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.write('code', APP + 'ui/Page.class', 'page')
        self.write('assets', 'patches/2215430.json', 'patch')
        self.write('native', 'libscreen.so', 'screen')
        self.write('java resources', 'droiddeck-build.properties', 'commit=1')
        self.put(TREES['resources'][0], 'table')
        self.put(TREES['manifest'][0], 'manifest')
        self.put('app/build.gradle', 'android {}')
        self.base = json.loads(json.dumps(quick_deploy.snapshot(self.root)))

    def put(self, path, text):
        path = self.root / path
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)

    def write(self, kind, name, text):
        self.put(TREES[kind][0] + '/' + name, text)

    def changes(self):
        return quick_deploy.changes(self.base, quick_deploy.snapshot(self.root, self.base))

    def test_code_resources_and_assets_travel_as_an_overlay(self):
        self.write('code', APP + 'ui/Page.class', 'edited')
        self.write('code', APP + 'ui/Page$New.class', 'new')
        self.put(TREES['resources'][0], 'edited')
        self.write('assets', 'patches/2215430.json', 'edited')
        changed = self.changes()
        self.assertEqual(set(changed['code']), {APP + 'ui/Page.class', APP + 'ui/Page$New.class'})
        self.assertEqual(set(changed['assets']), {'patches/2215430.json'})
        self.assertEqual(set(changed['resources']), {TREES['resources'][0]})

    def test_a_rebuild_with_the_same_content_changes_nothing(self):
        path = self.root / TREES['code'][0] / APP / 'ui/Page.class'
        os.utime(path, ns=(1, 1))
        self.assertFalse(any(self.changes().values()))

    def test_the_build_identity_does_not_need_an_apk(self):
        self.write('java resources', 'droiddeck-build.properties', 'commit=2')
        self.write('code', 'META-INF/app_release.kotlin_module', 'index')
        self.assertFalse(any(self.changes().values()))

    def test_what_an_overlay_cannot_carry_needs_an_apk(self):
        edits = [lambda: self.write('native', 'libscreen.so', 'edited'),
                 lambda: self.write('native', 'libnew.so', 'new'),
                 lambda: self.put(TREES['manifest'][0], 'edited'),
                 lambda: self.put('app/build.gradle', 'edited'),
                 lambda: self.write('java resources', 'rules.json', 'new'),
                 lambda: (self.root / TREES['assets'][0] / 'patches/2215430.json').unlink()]
        for index, edit in enumerate(edits):
            with self.subTest(index):
                self.setUp()
                edit()
                self.assertRaises(NeedsApk, self.changes)

    def test_classes_loaded_before_the_overlay_need_an_apk(self):
        for name in ['App', 'App$onCreate$1', 'core/AppLanguage', 'lab/LabOverlay$Callbacks', 'BuildInfo']:
            with self.subTest(name):
                self.setUp()
                self.write('code', APP + name + '.class', 'edited')
                self.assertRaises(NeedsApk, self.changes)
        self.setUp()
        self.write('code', APP + 'AppTile.class', 'edited')
        self.assertEqual(len(self.changes()['code']), 1)

    def test_the_overlay_is_refused_when_another_apk_is_installed(self):
        build = {'label': 'feat/x @ 1', 'baseApk': '/data/app/x y/base.apk', 'baseCommit': '1'}
        script = quick_deploy.stage_script('com.example', build, 'ab', True)
        self.assertIn("'/data/app/x y/base.apk' ] || exit 42", script)
        self.assertIn('feat\\/x @ 1', script)
        subprocess.run(['sh', '-n'], input=script, text=True, check=True)
        self.assertLess(script.index('exit 42'), script.index('cat >'))


if __name__ == '__main__':
    unittest.main()
