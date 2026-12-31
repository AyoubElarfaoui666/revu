"""Inspect a local Rivu release APK. Requires the Android SDK, JDK and GNU readelf."""
from pathlib import Path
import argparse
import os
import re
import subprocess
import tempfile
import zipfile

root = Path(__file__).resolve().parents[1]
sdk = Path(os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT') or Path.home() / 'Android/Sdk')
tools = sdk / 'build-tools/36.0.0'
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('flavor', choices=('full', 'lite'))
parser.add_argument('apk', type=Path)
args = parser.parse_args()


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def output(*command):
    return subprocess.check_output(command, text=True)


gradle = (root / 'app/build.gradle.kts').read_text()
version = re.search(r'versionName = "([^"]+)"', gradle)[1]
code = re.search(r'versionCode = (\d+)', gradle)[1]
badging = output(tools / 'aapt', 'dump', 'badging', args.apk)
require(f"package: name='org.rivu.app' versionCode='{code}' versionName='{version}'" in badging, 'Incorrect package or version')
require('application-debuggable' not in badging, 'Release is debuggable')
require("application-label:'Rivu'" in badging, 'Unexpected launcher label')
require("sdkVersion:'26'" in badging and "targetSdkVersion:'36'" in badging, 'Unexpected SDK range')
# Check the merged artifact, including permissions contributed by dependencies.
manifest = output(tools / 'aapt', 'dump', 'xmltree', args.apk, 'AndroidManifest.xml')
for attribute in ('allowBackup', 'usesCleartextTraffic'):
    require(re.search(rf'android:{attribute}\(0x[0-9a-f]+\)=\(type 0x12\)0x0\b', manifest),
            f'{attribute} must be explicitly disabled')
permissions = output(tools / 'aapt', 'dump', 'permissions', args.apk)
requested = set(re.findall(r"uses-permission(?:-sdk-\d+)?: name='([^']+)'", permissions))
reviewed = {'android.permission.' + name for name in (
    'INTERNET', 'ACCESS_NETWORK_STATE', 'POST_NOTIFICATIONS', 'FOREGROUND_SERVICE',
    'FOREGROUND_SERVICE_MEDIA_PLAYBACK', 'WAKE_LOCK', 'RECEIVE_BOOT_COMPLETED',
)}
reviewed.add('org.rivu.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION')
require('android.permission.INTERNET' in requested, 'No network permission')
require(not requested - reviewed, f'Review additional permissions: {sorted(requested - reviewed)}')
print('Merged manifest has reviewed permissions, backup off and cleartext off.')
subprocess.run([tools / 'zipalign', '-c', '-P', '16', '4', args.apk], check=True)
print(f'{args.flavor} release, org.rivu.app {version} ({code}), min SDK 26, target 36, zipalign passed')

# Check the actual optimized bytecode. A debug launch can't catch R8 removing
# the constructor Room needs when WorkManager initializes its database.
expected = {'androidx/work/impl/WorkDatabase_Impl': '()V'}
for worker in ('DiscoveryWorker', 'AiPreparationWorker', 'ChannelUploadWorker', 'MediaDownloadWorker'):
    expected[f'org/rivu/app/{worker}'] = '(Landroid/content/Context;Landroidx/work/WorkerParameters;)V'
dump = output(tools / 'dexdump', '-e', '-n', args.apk)
for cls, signature in expected.items():
    member = rf"\(in L{re.escape(cls)};\)\s+name\s+: '<init>'\s+type\s+: '{re.escape(signature)}'\s+access\s+: [^\n]*PUBLIC"
    require(re.search(member, dump), f'Missing public constructor after shrinking: {cls}{signature}')
del dump
print('Verified Room database and four WorkManager constructors in DEX.')

with zipfile.ZipFile(args.apk) as apk, tempfile.TemporaryDirectory() as temp:
    require(apk.testzip() is None, 'Damaged ZIP entry')
    names = apk.namelist()
    require('classes.dex' in names and 'AndroidManifest.xml' in names, 'Missing app code or manifest')
    require(not any(n.lower().endswith(('.gguf', '.onnx', '.jks', '.keystore', '.p12')) for n in names), 'Unexpected private key or AI weight file')
    native = [n for n in names if n.startswith('lib/') and n.endswith('.so')]
    ai = [n for n in native if 'onnxruntime' in n or 'bekko' in n]
    if args.flavor == 'lite':
        require(not ai, 'Unexpected AI runtime in Lite')
    else:
        for abi in ('arm64-v8a', 'x86_64'):
            for library in ('libbekko.so', 'libonnxruntime.so', 'libonnxruntime4j_jni.so'):
                require(f'lib/{abi}/{library}' in ai, f'Missing {abi}/{library}')
    for entry in native:
        path = Path(temp) / 'library.so'
        content = apk.read(entry)
        if entry.endswith('/libbekko.so'):
            require(not re.search(rb'/(?:home|Users)/[A-Za-z0-9_.-]+/', content),
                    f'Local build directory embedded in {entry}')
        path.write_bytes(content)
        loads = [line.split() for line in output('readelf', '-lW', path).splitlines() if line.strip().startswith('LOAD ')]
        require(loads and all(int(segment[-1], 16) >= 16384 for segment in loads), f'ELF alignment below 16 KB in {entry}')
    print(f'Checked {len(native)} native libraries, including {len(ai)} AI runtime files. All LOAD alignments at least 16 KB.')
