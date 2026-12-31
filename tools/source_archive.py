"""Make a shareable Rivu source ZIP without Gradle caches, keys, user data or APKs."""
from pathlib import Path
import re
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

root = Path(__file__).resolve().parents[1]
out = root / 'dist' / 'Rivu-global-discovery-source.zip'
out.parent.mkdir(exist_ok=True)
paths = set(root.glob('*.md')) | set(root.glob('*.gradle.kts'))
for file in ['.gitignore', 'LICENSE', 'gradle.properties', 'gradlew', 'gradlew.bat',
             'app/build.gradle.kts', 'app/proguard-rules.pro', 'app/.gitignore', 'buildSrc/build.gradle']:
    paths.add(root / file)
for folder in ['.github/workflows', 'app/src', 'assets', 'buildSrc/src', 'docs', 'fdroid',
               'gradle', 'licenses', 'native', 'scripts', 'tools']:
    paths.update(p for p in (root / folder).rglob('*') if p.is_file() and '__pycache__' not in p.parts)
with ZipFile(out, 'w') as source:
    for path in sorted(paths):
        name = path.relative_to(root).as_posix()
        if not path.is_file() or path.is_symlink() or not path.resolve().is_relative_to(root):
            raise ValueError(name)
        if path.suffix.lower() in {'.pem', '.p12', '.apk', '.aab', '.keystore', '.jks', '.key', '.pyc', '.onnx', '.gguf'}:
            raise ValueError(name)
        entry = ZipInfo(name)
        entry.compress_type = ZIP_DEFLATED
        entry.external_attr = (0o100755 if name in ('gradlew', 'native/build.sh') else 0o100644) << 16
        content = path.read_bytes()
        if re.search(rb'/(?:home|Users)/[A-Za-z0-9_.-]+/', content):
            raise ValueError(f'Local build directory embedded in {name}')
        source.writestr(entry, content)
with ZipFile(out) as source:
    if source.testzip() or not any('ExtractorUrlCompatibility' in n for n in source.namelist()):
        raise ValueError('Incomplete source archive')
    print(f'Checked {len(source.namelist())} source files in {out.name}')
