import importlib.util
from pathlib import Path
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location('site_build', ROOT / 'site/build.py')
site = importlib.util.module_from_spec(spec)
spec.loader.exec_module(site)


class SiteTest(unittest.TestCase):
    def test_every_game_has_a_page_linked_from_the_list(self):
        with tempfile.TemporaryDirectory() as out:
            site.build(Path(out))
            index = (Path(out) / 'index.html').read_text('utf-8')
            for game in site.load()['games']:
                self.assertIn(f'href="{game["slug"]}/"', index)
                self.assertTrue((Path(out) / game['slug'] / 'index.html').is_file())

    def test_the_readme_lists_the_same_games(self):
        text = (ROOT / 'README.md').read_text('utf-8')
        self.assertEqual(text, site.readme(text, site.load()), 'run site/build.py --readme')


if __name__ == '__main__':
    unittest.main()
