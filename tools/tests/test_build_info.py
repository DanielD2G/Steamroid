import importlib.util
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location('build_info', ROOT / 'tools/ci/build_info.py')
build_info = importlib.util.module_from_spec(spec)
spec.loader.exec_module(build_info)


class BuildInfoTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        for command in [['init', '-q', '-b', 'feat/x'], ['config', 'user.name', 'Test'], ['config', 'user.email', 'test@example.com'],
                        ['commit', '-q', '--allow-empty', '-m', 'first', '--date', '2026-01-02T03:04:05Z']]:
            subprocess.run(['git', '-C', self.root, *command], check=True)
        self.commit = build_info.git('rev-parse', 'HEAD', root=self.root)

    def test_a_local_build_describes_the_checkout(self):
        info = build_info.collect({}, self.root)
        self.assertEqual(info['commit'], self.commit)
        self.assertEqual(info['label'], f'local clean · feat/x at {self.commit[:7]}')
        self.assertGreater(int(info['commitTime']), 1_700_000_000_000)
        self.assertEqual(info['black'], '')
        black = '7f224e3' + 'f' * 33
        subprocess.run(['git', '-C', self.root, 'update-index', '--add', '--cacheinfo', f'160000,{black},external/Black'], check=True)
        subprocess.run(['git', '-C', self.root, 'commit', '-q', '-m', 'black'], check=True)
        self.assertEqual(build_info.collect({}, self.root)['black'], '7f224e3')
        subprocess.run(['git', '-C', self.root, 'reset', '-q', '--hard', self.commit], check=True)
        (self.root / 'new').touch()
        self.assertTrue(build_info.label({}, self.root).startswith('local dirty · '))

    def test_ci_values_win(self):
        info = build_info.collect({'GITHUB_ACTIONS': 'true', 'DROIDDECK_BUILD_LABEL': 'pr7 at abc1234', 'DROIDDECK_SOURCE_COMMIT': 'a' * 40,
                                   'DROIDDECK_BUILD_TREE_STATE': 'dirty'}, self.root)
        self.assertEqual((info['label'], info['commit']), ('remote dirty · pr7 at abc1234', 'a' * 40))

    def test_a_commit_that_looks_like_an_option_is_not_one(self):
        self.assertEqual(build_info.collect({'DROIDDECK_SOURCE_COMMIT': '--output=/tmp/x'}, self.root)['commitTime'], '0')

    def test_values_survive_the_properties_format(self):
        text = build_info.properties({'a': ' x\\y·=#\nz', 'b': '😀'})
        self.assertEqual(text, 'a=\\ x\\\\y\\u00b7=# z\nb=\\ud83d\\ude00\n')


if __name__ == '__main__':
    unittest.main()
