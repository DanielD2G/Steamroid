import contextlib
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "black"))
import patches  # noqa: E402


class PatchesTest(unittest.TestCase):
    def patch(self, *results):
        return {"id": "p", "version": 2, "games": [], "env": {"BLACK_X": "1"}, "args": "",
                "results": [dict(zip(("app", "build", "patch", "result"), r)) for r in results]}

    def test_the_apps_patches_are_valid(self):
        self.assertTrue(patches.load())

    def test_state_follows_the_app(self):
        tried = self.patch(("7", "100", 2, "works"), ("7", "200", 2, "broken"))
        self.assertEqual([patches.state(tried, "7", b) for b in ("100", "200", "300")], ["works", "broken", "broken"])
        self.assertEqual(patches.state(self.patch(("7", "", 2, "works")), "7"), "worked in another build")
        self.assertEqual(patches.state(self.patch(("7", "100", 1, "broken")), "7", "100"), "untested")
        good = [(app, "1", 2, "works") for app in "123"]
        self.assertEqual(patches.state(self.patch(*good), "9"), "likely")
        self.assertEqual(patches.state(self.patch(*good, ("4", "1", 2, "broken")), "9"), "untested")

    def test_a_try_is_written_down(self):
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp)
            patch = {**self.patch(), "name": {"en": "P"}, "about": {"en": ""}, "changes_image": False}
            (folder / "p.json").write_text(json.dumps(patch))
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(patches.main(["record", "p", "7", "works", "--build", "100", "--fps", "30", "34"], folder), 0)
                self.assertEqual(patches.main(["record", "p", "7", "works", "--build", "?"], folder), 1)
            saved = patches.load(folder)["p"]
            self.assertEqual(patches.state(saved, "7", "100"), "works")
            self.assertEqual(len(saved["results"]), 1)
            self.assertEqual(saved["results"][0]["fps"], [30, 34])


if __name__ == "__main__":
    unittest.main()
