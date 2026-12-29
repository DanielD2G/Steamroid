#!/usr/bin/env python3
"""Build the current tree and put it on the reserved device as fast as the change allows.

The first run installs the whole APK and records what it was built from. Later runs compare the new build
with that record: when only code, resources or assets changed, just those files travel to the app, which
loads them over its APK at the next start (docs/lab-builds.md). Anything else installs a new APK.
"""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import shlex
import shutil
import subprocess
import sys
import tempfile
import time
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile

ROOT = Path(__file__).resolve().parents[1]
INTERMEDIATES = 'app/build/intermediates/'
RESOURCES = INTERMEDIATES + 'linked_resources_binary_format/release/processReleaseResources/linked-resources-binary-format-release.ap_'
APK = ROOT / 'app/build/outputs/apk/release/app-release.apk'
RECORD = ROOT / 'app/build/quick-deploy.json'
TREES = {
    'code': ['app/build/tmp/kotlin-classes/release',
             INTERMEDIATES + 'javac/release/compileReleaseJavaWithJavac/classes'],
    'resources': [RESOURCES],
    'assets': [INTERMEDIATES + 'assets/release/mergeReleaseAssets'],
    'native': [INTERMEDIATES + 'merged_native_libs/release/mergeReleaseNativeLibs/out/lib/arm64-v8a'],
    'manifest': [INTERMEDIATES + 'packaged_manifests/release/processReleaseManifestForPackage/AndroidManifest.xml'],
    'java resources': [INTERMEDIATES + 'java_res/release/processReleaseJavaRes/out'],
    'build files': ['app/build.gradle', 'build.gradle', 'settings.gradle',
                    'gradle.properties', 'gradle/wrapper/gradle-wrapper.properties'],
}
OVERLAID = ('code', 'resources', 'assets')
TASKS = [':app:compileReleaseKotlin', ':app:compileReleaseJavaWithJavac', ':app:processReleaseResources',
         ':app:mergeReleaseAssets', ':app:mergeReleaseNativeLibs', ':app:processReleaseManifestForPackage',
         ':app:processReleaseJavaRes']
# Loaded from the APK before an overlay can be.
BEFORE_OVERLAY = tuple('com/droiddeck/launcher/' + name for name in
                       ('App', 'BuildInfo', 'core/AppLanguage', 'lab/LabOverlay'))
BUILD_CONFIG = 'com/droiddeck/launcher/BuildConfig.class'
LAUNCHER = 'com.droiddeck.launcher.FrontEndActivity'
STALE_INSTALL = 42
NOT_LOADED = 43


class NeedsApk(Exception):
    pass


def ignored(kind, name):
    # Kotlin's module index and the build's identity change without changing what the app does.
    return kind in ('code', 'java resources') and (
        name.startswith('META-INF/') or name in ('droiddeck-build.properties', 'kotlin-tooling-metadata.json'))


def snapshot(root=ROOT, known=None):
    """Digest every build output by kind; files whose size and time match `known` are not read again."""
    result = {}
    for kind, trees in TREES.items():
        before, files = (known or {}).get(kind, {}), {}
        for tree in trees:
            base = root / tree
            paths = sorted(base.rglob('*')) if base.is_dir() else [base] if base.is_file() else []
            for path in paths:
                name = path.relative_to(base).as_posix() if base.is_dir() else tree
                if not path.is_file() or ignored(kind, name):
                    continue
                stat, old = path.stat(), before.get(name)
                stamp = [stat.st_size, stat.st_mtime_ns]
                if old and old['stamp'] == stamp and old['path'] == path.relative_to(root).as_posix():
                    files[name] = old
                else:
                    files[name] = {'path': path.relative_to(root).as_posix(), 'stamp': stamp,
                                   'sha256': hashlib.sha256(path.read_bytes()).hexdigest()}
        result[kind] = files
    return result


def changes(base, current):
    """Map each kind to the paths that differ from the installed APK, or raise NeedsApk."""
    result = {}
    for kind in TREES:
        old, new = base.get(kind, {}), current[kind]
        result[kind] = {name: item['path'] for name, item in new.items()
                        if name not in old or old[name]['sha256'] != item['sha256']}
        gone = sorted(old.keys() - new.keys())
        if kind not in OVERLAID and (result[kind] or gone):
            raise NeedsApk(kind + ' changed: ' + ', '.join((sorted(result[kind]) + gone)[:3]))
        if kind == 'assets' and gone:
            raise NeedsApk('assets were removed: ' + ', '.join(gone[:3]))
    early = sorted(name for name in result['code']
                   if name.removesuffix('.class').split('$')[0].removesuffix('Kt') in BEFORE_OVERLAY)
    if early:
        raise NeedsApk('it loads before an overlay can: ' + ', '.join(early[:3]))
    return result


def dex(classes, output, sdk, java, root=ROOT):
    jar = output / 'classes.jar'
    with ZipFile(jar, 'w', ZIP_STORED) as archive:
        for name, path in sorted(classes.items()):
            archive.write(root / path, name)
    d8 = max((sdk / 'build-tools').glob('*/lib/d8.jar'), key=lambda path: [int(n) for n in path.parts[-3].split('.') if n.isdigit()])
    platform = sdk / 'platforms/android-34/android.jar'
    subprocess.run([str(java), '-XX:TieredStopAtLevel=1', '-XX:+UseSerialGC', '-cp', str(d8), 'com.android.tools.r8.D8',
                    '--release', '--min-api', '26', '--lib', str(platform), '--output', str(output), str(jar)],
                   check=True)
    return sorted(output.glob('classes*.dex'))


def pack(changed, work, sdk, java, root=ROOT):
    overlay = work / 'overlay.apk'
    # The app refuses an overlay without code, so one always travels.
    classes = changed['code'] or {BUILD_CONFIG: TREES['code'][1] + '/' + BUILD_CONFIG}
    if changed['resources']:
        shutil.copyfile(root / RESOURCES, overlay)
    with ZipFile(overlay, 'a' if overlay.exists() else 'w', ZIP_DEFLATED, compresslevel=1) as archive:
        for path in dex(classes, work, sdk, java, root):
            archive.write(path, path.name, ZIP_STORED)
        for name, path in sorted(changed['assets'].items()):
            archive.write(root / path, 'assets/' + name, ZIP_STORED)
    return overlay


def application_id(apk=APK):
    return json.loads((apk.parent / 'output-metadata.json').read_text())['applicationId']


def git(*arguments):
    return subprocess.run(['git', '-C', str(ROOT), *arguments], capture_output=True, text=True).stdout.strip()


def gradle(tasks, env):
    subprocess.run(['./gradlew', '-q', *tasks], cwd=ROOT, env=env, check=True)


class Device:
    def __init__(self, sdk, package):
        self.package = package
        self.adb = os.environ.get('ADB') or str(sdk / 'platform-tools/adb')
        self.env = dict(os.environ, DROIDDECK_PACKAGE=package)
        result = subprocess.run([sys.executable, str(ROOT / 'tools/adb_device.py'), '--adb', self.adb],
                                capture_output=True, text=True)
        if result.returncode:
            raise SystemExit(result.stderr.strip() or 'No device')
        self.serial = result.stdout.strip()

    def control(self, *arguments, **options):
        return subprocess.run([sys.executable, str(ROOT / 'tools/droiddeckctl'), '--adb', self.adb,
                               '--serial', self.serial, *arguments], env=self.env, **options)

    def shell(self, script):
        return self.control('adb', 'shell', script, capture_output=True, text=True)

    def installed_path(self):
        lines = self.shell('pm path ' + self.package).stdout.split()
        return next((line.removeprefix('package:') for line in lines if line.endswith('/base.apk')), None)


def stage_script(package, build, sha256, compiled):
    """Run on the device with overlay.apk on stdin, in one trip: each one checks the reservation again.

    `am broadcast` answers in milliseconds, while `content call` starts a runtime and takes a second.
    """
    files = f'/sdcard/Android/data/{package}/files'
    request = base64.b64encode(json.dumps({'build': json.dumps(build), 'sha256': sha256}).encode()).decode()
    reported = '"lab":' + json.dumps(build['label']).replace('/', '\\/')  # as Android's JSONObject writes it
    recompile = f'cmd package compile -m verify -f {package} >/dev/null'
    return f"""set -e
[ "$(pm path {package} </dev/null | sed -n 's/^package://p' | grep '/base.apk$')" = {shlex.quote(build['baseApk'])} ] || exit {STALE_INSTALL}
mkdir -p {files}/lab
cat > {files}/lab/overlay.apk
ask() {{
    answer={files}/agent-calls/quick-$1.json
    rm -f $answer
    am broadcast -f 32 -n {package}/com.droiddeck.launcher.agent.AgentCallReceiver --es id quick-$1 --es method "$@" >/dev/null
    tries=0
    until [ -f $answer ]; do
        tries=$((tries + 1))
        [ $tries -lt 200 ] || {{ echo "no answer to $1" >&2; exit 1; }}
        sleep 0.05
    done
    cat $answer
    rm $answer
}}
reply=$(ask lab-stage --es request {request})
case "$reply" in *'"ok":true'*) ;; *) echo "$reply" >&2; exit 1 ;; esac
{f"""case "$reply" in *'"recompile":true'*) {recompile} ;; esac""" if compiled else recompile}
am force-stop {package}
am start -W -n {package}/{LAUNCHER} >/dev/null
case "$(ask state)" in *{shlex.quote(reported)}*) ;; *) exit {NOT_LOADED} ;; esac
"""


def overlay(record, changed, device, sdk, java):
    label = f"{git('branch', '--show-current') or 'detached'} @ {git('rev-parse', '--short', 'HEAD')} {time.strftime('%H:%M:%S')}"
    with tempfile.TemporaryDirectory() as directory:
        work = Path(directory)
        apk = pack(changed, work, sdk, java)
        content = apk.read_bytes()
    build = {'label': label, 'baseCommit': record['commit'], 'baseApk': record['path']}
    script = stage_script(device.package, build, hashlib.sha256(content).hexdigest(), record.get('compiled'))
    result = device.control('adb', 'shell', '-T', script, input=content, capture_output=True)
    if result.returncode == STALE_INSTALL:
        raise NeedsApk('another APK was installed since')
    if result.returncode == NOT_LOADED:
        raise SystemExit('The overlay was staged, but the app did not report it. Check `droiddeckctl state`.')
    if result.returncode:
        raise SystemExit('The app did not take the overlay: ' + (result.stderr or result.stdout).decode(errors='replace').strip())
    counts = ', '.join(f'{len(changed[kind])} {kind}' for kind in OVERLAID if changed[kind]) or 'no changes'
    print(f'Running {label}: {counts} ({len(content) / 1e3:.0f} kB)')


def install(device, env):
    gradle([':app:assembleRelease', '-x', 'lintVitalAnalyzeRelease'], env)
    current = snapshot()
    RECORD.unlink(missing_ok=True)
    device.control('install', str(APK), check=True)
    info = dict(line.split('=', 1) for line in (ROOT / 'app/build/buildInfo/droiddeck-build.properties').read_text().splitlines())
    record = {'serial': device.serial, 'package': device.package, 'path': device.installed_path(),
              'commit': info['commit'], 'files': current}
    # Without compiled code, overlaid classes cannot be bypassed by copies inlined into their callers.
    record['compiled'] = device.shell(f'cmd package compile -m verify -f {device.package}').returncode == 0
    RECORD.write_text(json.dumps(record))
    device.control('app', 'front', stdout=subprocess.DEVNULL)
    print(f'Installed {APK.name} on {device.serial}: {record["path"]}')


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('--full', action='store_true', help='install a new APK even when an overlay is enough')
    options = parser.parse_args()
    sdk = Path(os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT') or Path.home() / 'Library/Android/sdk')
    java_home = os.environ.get('JAVA_HOME') or '/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home'
    env = dict(os.environ, ANDROID_HOME=str(sdk), ANDROID_SDK_ROOT=str(sdk), JAVA_HOME=java_home)
    started = time.monotonic()
    record = json.loads(RECORD.read_text()) if RECORD.is_file() and not options.full else None
    device = Device(sdk, record['package'] if record else os.environ.get('DROIDDECK_PACKAGE', 'com.danielg.steamroid'))
    try:
        if not record:
            raise NeedsApk('--full' if options.full else 'no APK recorded for this checkout yet')
        if record['serial'] != device.serial:
            raise NeedsApk('the recorded APK is on ' + record['serial'])
        gradle(TASKS, env)
        built = time.monotonic()
        overlay(record, changes(record['files'], snapshot(known=record['files'])), device, sdk, Path(java_home) / 'bin/java')
        print(f'{built - started:.1f} s building, {time.monotonic() - built:.1f} s deploying')
    except NeedsApk as reason:
        print(f'Installing a full APK: {reason}')
        install(device, env)
        print(f'{time.monotonic() - started:.1f} s')


if __name__ == '__main__':
    try:
        main()
    except subprocess.CalledProcessError as error:
        sys.exit(f'{Path(error.cmd[0]).name} failed with exit code {error.returncode}')
