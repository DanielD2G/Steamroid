import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
ELF = b'\x7fELF\x02' + bytes(13) + b'\xb7\0'

FAKE_CTL = r'''#!/bin/bash
# Stands in for droiddeckctl: the device's /sdcard is a folder here.
[[ $1 == adb ]] || exit 9
shift
case $1 in
    shell)
        echo shell >> "$FAKE/calls"
        exec bash -c "${2//\/sdcard/$FAKE/sdcard}" ;;
    push)
        echo "push ${3##*/}" >> "$FAKE/calls"
        [[ -z "${FAIL_PUSH:-}" ]] || { head -c 10 "$2" > "${3//\/sdcard/$FAKE/sdcard}"; exit 1; }
        cp "$2" "${3//\/sdcard/$FAKE/sdcard}" ;;
esac
'''
SHA256SUM = r'''#!/bin/bash
if (($#)); then shasum -a 256 "$@"; else shasum -a 256; fi
'''
STAT = '#!/bin/bash\nwc -c < "$3" | tr -d " "\n'
FAKE_BUILD = r'''#!/bin/bash
[[ ! -f "$BLACK_SOURCE/broken" ]] || exit 1
echo "building noise"
echo "$BLACK_FAST" > "$FAKE/fast"
mkdir -p "$1/arm64-v8a"
cp "$BLACK_SOURCE/black.bin" "$1/arm64-v8a/libblackrun.so"
cp "$BLACK_SOURCE/screen.bin" "$1/arm64-v8a/libscreen.so"
'''


class PushTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.dir = Path(temp.name)
        tools = self.dir / 'repo/tools'
        (tools / 'black').mkdir(parents=True)
        shutil.copy(ROOT / 'tools/black/push.sh', tools / 'black/push.sh')
        self.script(tools / 'droiddeckctl', FAKE_CTL)
        self.script(tools / 'black/build.sh', FAKE_BUILD)
        self.script(self.dir / 'bin/sha256sum', SHA256SUM)
        self.script(self.dir / 'bin/stat', STAT)
        self.push = tools / 'black/push.sh'
        self.files = self.dir / 'sdcard/Android/data/com.danielg.steamroid/files'
        self.files.mkdir(parents=True)
        self.black = self.files / 'black'

    def script(self, path, text):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)
        path.chmod(0o755)

    def binary(self, name='tool', mark=b'1'):
        path = self.dir / name
        path.write_bytes(ELF + mark)
        return path

    def checkout(self, name='n2-cpu', mark=b'1', screen=b'1'):
        path = self.dir / name
        if not path.exists():
            path.mkdir()
            (path / 'black.bin').write_bytes(b'')
            git = ['git', '-C', str(path), '-c', 'user.name=t', '-c', 'user.email=t@t']
            subprocess.run([*git, 'init', '-q'], check=True)
            subprocess.run([*git, 'add', '.'], check=True)
            subprocess.run([*git, 'commit', '-qm', 'x'], check=True)
        (path / 'black.bin').write_bytes(ELF + mark)
        (path / 'screen.bin').write_bytes(ELF + screen)
        return path

    def run_push(self, *args, code=0, **env):
        (self.dir / 'calls').write_text('')
        result = subprocess.run([str(self.push), *map(str, args)], text=True, capture_output=True, env={
            **{k: v for k, v in os.environ.items() if k != 'BLACK_FAST'}, 'PATH': f'{self.dir}/bin:{os.environ["PATH"]}', 'FAKE': str(self.dir), **env})
        self.assertEqual(code, result.returncode, result.stderr)
        self.pushed = [c.split()[1] for c in (self.dir / 'calls').read_text().splitlines() if c.startswith('push')]
        return result.stdout

    def answer(self, *args, **kw):
        return dict(line.split('=', 1) for line in self.run_push(*args, **kw).splitlines())

    def default(self):
        return (self.black / 'default').read_text().strip()

    def leftovers(self):
        return sorted(p.name for p in self.black.iterdir() if p.name not in ('versions', 'default'))

    def test_a_checkout_is_named_after_its_folder_and_selected(self):
        out = self.answer(self.checkout())
        self.assertEqual(('n2-cpu', 'black,libscreen.so', 'yes'), (out['name'], out['sent'], out['selected']))
        self.assertTrue(out['build'].endswith('+'))
        self.assertTrue(out['push_seconds'].isdigit() and out['build_seconds'].isdigit())
        version = self.black / 'versions/n2-cpu'
        self.assertEqual({'black', 'libscreen.so', 'version'}, {p.name for p in version.iterdir()})
        self.assertEqual(out['build'], (version / 'version').read_text().strip())
        self.assertEqual('n2-cpu', self.default())
        self.assertEqual([], self.leftovers())

    def test_only_what_changed_is_sent(self):
        self.run_push(self.checkout())
        self.assertEqual('none', self.answer(self.checkout())['sent'])
        self.assertEqual([], self.pushed)
        self.assertEqual('black', self.answer(self.checkout(mark=b'2'))['sent'])
        self.assertEqual(['black'], self.pushed)
        self.assertEqual(ELF + b'1', (self.black / 'versions/n2-cpu/libscreen.so').read_bytes())
        self.assertEqual('libscreen.so', self.answer(self.checkout(mark=b'2', screen=b'2'))['sent'])
        self.assertEqual(ELF + b'2', (self.black / 'versions/n2-cpu/black').read_bytes())
        self.assertEqual(['n2-cpu'], [p.name for p in (self.black / 'versions').iterdir()])
        self.assertEqual([], self.leftovers())

    def test_a_binary_drops_the_display_library_of_the_version_it_replaces(self):
        self.run_push(self.checkout())
        self.run_push(self.binary(), '--name', 'n2-cpu')
        version = self.black / 'versions/n2-cpu'
        self.assertFalse((version / 'libscreen.so').exists())
        self.assertEqual(hashlib.sha256(ELF + b'1').hexdigest()[:8], (version / 'version').read_text().strip())
        self.run_push(self.binary(), '--name', 'n2-cpu')
        self.assertEqual([], self.pushed)

    def test_no_select_leaves_the_default_and_the_other_versions(self):
        self.run_push(self.binary(), '--name', 'first one')
        self.assertEqual('no', self.answer(self.binary(mark=b'2'), '--name', 'second', '--no-select')['selected'])
        self.assertEqual('first one', self.default())
        self.assertEqual(ELF + b'1', (self.black / 'versions/first one/black').read_bytes())
        self.assertEqual(ELF + b'2', (self.black / 'versions/second/black').read_bytes())

    def test_list_use_and_clear(self):
        self.run_push(self.binary(), '--name', 'a')
        self.run_push(self.binary(mark=b'2'), '--name', 'b')
        rows = [line.split('\t') for line in self.run_push('--list').splitlines()]
        self.assertEqual([['bundled', ''], ['a', ''], ['b', '*']], [[r[0], r[3]] for r in rows])
        self.assertEqual(str(len(ELF) + 1), rows[1][2])
        self.assertEqual({'name': 'a', 'selected': 'yes'}, self.answer('--use', 'a'))
        self.assertEqual('a', self.default())
        self.run_push('--use', 'nothing', code=6)
        self.run_push('--use', "x'; rm -rf /", code=6)
        self.assertEqual('a', self.default())
        self.run_push('--clear')
        self.assertEqual('bundled', self.default())
        self.assertTrue(self.run_push('--list').startswith('bundled\t\t\t*'))
        self.assertTrue((self.black / 'versions/a/black').exists())

    def test_a_failed_transfer_leaves_the_version_as_it_was(self):
        self.run_push(self.binary(), '--name', 'a')
        self.run_push(self.binary(mark=b'2'), '--name', 'a', code=1, FAIL_PUSH='1')
        self.assertEqual(ELF + b'1', (self.black / 'versions/a/black').read_bytes())
        self.assertEqual([], self.leftovers())

    def test_the_single_black_of_the_old_layout_is_kept(self):
        self.black.mkdir()
        for name, data in (('black', ELF), ('libscreen.so', ELF), ('version', b'old 1234567')):
            (self.black / name).write_bytes(data)
        self.run_push(self.binary(), '--name', 'new', '--no-select')
        self.assertEqual('pushed', self.default())
        self.assertEqual({'black', 'libscreen.so', 'version'}, {p.name for p in (self.black / 'versions/pushed').iterdir()})
        self.assertEqual([], self.leftovers())

    def test_a_checkout_gets_its_fast_build_unless_asked_for_release(self):
        checkout = self.checkout()
        fast = lambda: (self.dir / 'fast').read_text().strip()
        self.assertNotIn('fast', self.answer(checkout)['build'])
        self.assertEqual('1', fast())
        self.script(checkout / 'tools/android-fast', '')
        self.assertTrue(self.answer(checkout)['build'].endswith('+ fast'))
        self.assertTrue(self.answer(checkout, '--release')['build'].endswith('+'))
        self.assertEqual('0', fast())
        self.assertTrue(self.answer(checkout, BLACK_FAST='0')['build'].endswith('+'))
        self.assertEqual('0', fast())

    def test_errors_have_their_own_codes(self):
        text = self.dir / 'notes'
        text.write_text('not a program at all')
        self.run_push(text, code=3)
        self.run_push(code=2)
        self.run_push(self.binary(), '--name', '../x', code=2)
        self.run_push(self.binary(), '--name', 'Bundled', code=2)
        self.run_push(self.dir / 'missing', code=2)
        broken = self.checkout('broken-one')
        (broken / 'broken').write_text('')
        self.run_push(broken, code=5)
        shutil.rmtree(self.files)
        self.run_push(self.binary(), code=4)


if __name__ == '__main__':
    unittest.main()
