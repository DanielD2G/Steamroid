import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BLACK = ROOT / "external/Black/android"


@unittest.skipUnless(shutil.which("c++") and (BLACK / "frame_pacing.h").exists(), "needs a C++ compiler and external/Black")
class FrameLimitTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.folder = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.folder.cleanup)
        cls.program = cls.folder.name + "/limit"
        subprocess.run(["c++", "-std=c++20", "-Wall", "-Wextra", "-Werror", "-I", str(ROOT / "app/src/main/cpp/steamroid"),
                        "-I", str(BLACK), str(ROOT / "tools/tests/black_frame_limit_harness.cpp"), "-o", cls.program], check=True)

    def play(self, limit, images=5, interval=1, even=1, hz=120, render_us=4000):
        out = subprocess.run([self.program, *map(str, (limit, images, interval, even, hz, render_us))],
                             check=True, capture_output=True, text=True).stdout
        frames = [tuple(map(int, line.split())) for line in out.splitlines()]
        return [f[0] for f in frames], [f[1] for f in frames]

    @staticmethod
    def rate(times):
        return (len(times) - 1) * 1e6 / (times[-1] - times[0])

    def test_the_game_itself_runs_at_the_limit(self):
        for limit in (20, 30, 40, 60, 90, 120, 165):
            for images in (3, 4, 5):
                for interval in (0, 1):
                    for even in (0, 1):
                        with self.subTest(limit=limit, images=images, interval=interval, even=even):
                            started, shown = self.play(limit, images, interval, even, hz=165, render_us=2000)
                            self.assertAlmostEqual(self.rate(started[700:]), limit, delta=limit * .02)
                            self.assertAlmostEqual(self.rate(shown[700:]), limit, delta=limit * .02)

    def test_frames_are_evenly_spaced_when_the_limit_divides_the_refresh_rate(self):
        for limit, hz in ((30, 60), (40, 120), (60, 120), (60, 60), (30, 120)):
            with self.subTest(limit=limit, hz=hz):
                _, shown = self.play(limit, hz=hz)
                gaps = [b - a for a, b in zip(shown[700:], shown[701:])]
                self.assertLess(max(gaps) - min(gaps), 3)

    def test_a_limited_game_does_not_queue_frames_even_after_a_stall(self):
        for limit in (30, 60):
            for images in (3, 5):
                with self.subTest(limit=limit, images=images):
                    started, shown = self.play(limit, images)
                    worst = max(s - g for g, s in list(zip(started, shown))[620:])
                    self.assertLess(worst, 1.5e6 / limit + 2 * 1e6 / 120)

    def test_a_game_slower_than_the_limit_is_not_slowed_down(self):
        started, _ = self.play(60, render_us=25000)
        self.assertAlmostEqual(self.rate(started[700:]), 40, delta=.5)

    def test_half_rate_vsync_stays_at_half_rate(self):
        started, _ = self.play(90, interval=2)
        self.assertAlmostEqual(self.rate(started[700:]), 60, delta=1)


if __name__ == "__main__":
    unittest.main()
