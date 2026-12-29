import shutil
import statistics
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BLACK = ROOT / "external/Black/android"


@unittest.skipUnless(shutil.which("c++") and (BLACK / "frame_pacing.h").exists(), "needs a C++ compiler and external/Black")
class InterleaveTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.folder = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.folder.cleanup)
        cls.program = cls.folder.name + "/interleave"
        subprocess.run(["c++", "-std=c++20", "-Wall", "-Wextra", "-Werror", "-I", str(ROOT / "app/src/main/cpp/steamroid"),
                        "-I", str(BLACK), str(ROOT / "tools/tests/black_interleave_harness.cpp"), "-o", cls.program], check=True)

    def play(self, fps, hz, work_us=4000, jitter_us=0, limited=False, burst=0):
        out = subprocess.run([self.program, *map(str, (fps, hz, work_us, jitter_us, int(limited), burst))],
                             check=True, capture_output=True, text=True).stdout
        return [tuple(map(int, line.split())) for line in out.splitlines()]

    def test_twice_the_pictures_evenly_spaced(self):
        for fps, hz in ((30, 60), (30, 120), (40, 120), (45, 90), (60, 120)):
            for limited in (False, True):
                for jitter in (0, 2000):
                    with self.subTest(fps=fps, hz=hz, limited=limited, jitter=jitter):
                        shown = self.play(fps, hz, jitter_us=jitter, limited=limited)[-600:]
                        self.assertEqual([made for _, made, _ in shown], [1, 0] * 300)
                        gaps = [b[0] - a[0] for a, b in zip(shown, shown[1:])]
                        self.assertAlmostEqual(statistics.mean(gaps), 5e5 / fps, delta=5e5 / fps * .01)
                        self.assertLessEqual(max(gaps) - min(gaps), 2e6 / hz + 10)

    def test_the_game_waits_half_a_frame_and_what_the_gpu_needs(self):
        for fps, hz in ((30, 120), (60, 120)):
            with self.subTest(fps=fps, hz=hz):
                delays = [delay for _, made, delay in self.play(fps, hz)[-600:] if not made]
                self.assertLessEqual(statistics.mean(delays), 5e5 / fps + 4000 + 1e6 / hz)

    def test_no_generated_pictures_without_room_for_them(self):
        self.assertFalse(any(made for _, made, _ in self.play(100, 120)))
        self.assertFalse(any(made for _, made, _ in self.play(60, 60)))

    def test_a_queue_of_frames_does_not_delay_the_ones_after_it(self):
        for fps, hz in ((60, 120), (30, 60)):
            with self.subTest(fps=fps, hz=hz):
                usual = [delay for _, made, delay in self.play(fps, hz)[-200:] if not made]
                after = self.play(fps, hz, burst=5)[-200:]
                self.assertLessEqual(statistics.mean(delay for _, made, delay in after if not made), statistics.mean(usual) + 1e6 / hz)
                self.assertEqual([made for _, made, _ in after], [1, 0] * 100)

    def test_a_pause_is_not_filled(self):
        shown = self.play(30, 120)
        long = [b for a, b in zip(shown, shown[1:]) if b[0] - a[0] > 200000]
        self.assertEqual([made for _, made, _ in long], [0])


if __name__ == "__main__":
    unittest.main()
