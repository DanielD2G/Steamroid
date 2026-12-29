import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


@unittest.skipUnless(shutil.which("c++"), "needs a C++ compiler")
class PictureTest(unittest.TestCase):
    def test_a_logo_is_a_picture_and_an_opaque_black_frame_or_a_cursor_is_not(self):
        with tempfile.TemporaryDirectory() as folder:
            program = folder + "/picture"
            subprocess.run(["c++", "-std=c++20", "-Wall", "-Wextra", "-Werror", "-I", str(ROOT / "app/src/main/cpp/steamroid"),
                            str(ROOT / "tools/tests/black_picture_harness.cpp"), "-o", program], check=True)
            for cells, light, answer in ((0, 0, "black"), (576, 12, "black"), (2, 255, "black"), (12, 200, "picture"), (576, 128, "picture")):
                with self.subTest(cells=cells, light=light):
                    out = subprocess.run([program, str(cells), str(light)], check=True, capture_output=True, text=True).stdout
                    self.assertEqual(answer, out.strip())


if __name__ == "__main__":
    unittest.main()
