"""Package the native image after smoke tests; CI must call this only on success."""
import hashlib
import json
import os
import platform
import sys
import tarfile
import zipfile
from pathlib import Path

root = Path(__file__).resolve().parents[1]
target = root / 'target' / 'distribution'


def main():
    label, binary = sys.argv[1:]
    binary = Path(binary).resolve()
    os_name = {'Windows': 'windows', 'Linux': 'linux', 'Darwin': 'macos'}[platform.system()]
    arch = {'amd64': 'x64', 'x86_64': 'x64', 'arm64': 'arm64', 'aarch64': 'arm64'}[platform.machine().lower()]
    if label != os_name + '-' + arch or not binary.is_file():
        raise SystemExit('Binary does not match packaging host/platform.')
    marker = root / 'target' / 'native-verification.json'
    if not marker.is_file() or json.loads(marker.read_text(encoding='utf-8')).get('sha256') != hashlib.sha256(binary.read_bytes()).hexdigest():
        raise SystemExit('This exact executable has not passed the native smoke test.')
    target.mkdir(parents=True, exist_ok=True)
    assets = [(file, file.name) for file in (binary, root / 'LICENSE', root / 'THIRD-PARTY-NOTICES.txt', root / 'docs' / 'native-build.md', marker)]
    assets.append((root / 'tools' / 'source-parsers.txt', 'tools/source-parsers.txt'))
    # The native archive has no readable JAR metadata; include its actual license resources.
    license_dir = root / 'target' / 'native-licenses'
    license_dir.mkdir(exist_ok=True)
    with zipfile.ZipFile(root / 'target' / 'ea-generator.jar') as jar:
        for entry in jar.namelist():
            parts = Path(entry).parts
            if entry.endswith('/') or not entry.startswith('META-INF/') or '..' in parts or not any(x in entry.upper() for x in ('LICENSE', 'NOTICE', 'COPYRIGHT')):
                continue
            local = license_dir.joinpath(*parts)
            local.parent.mkdir(parents=True, exist_ok=True)
            local.write_bytes(jar.read(entry))
            assets.append((local, 'licenses/' + entry))
    graal_legal = Path(os.environ.get('JAVA_HOME', '')) / 'legal'
    if not graal_legal.is_dir():
        raise SystemExit('JAVA_HOME must identify GraalVM with its legal notices for packaging.')
    for file in graal_legal.rglob('*'):
        if file.is_file():
            assets.append((file, 'licenses/graalvm/' + file.relative_to(graal_legal).as_posix()))
    archive = target / ('ea-generator-' + label + ('.zip' if os_name == 'windows' else '.tar.gz'))
    if os_name == 'windows':
        with zipfile.ZipFile(archive, 'w', zipfile.ZIP_DEFLATED) as out:
            for asset, name in assets:
                out.write(asset, name)
    else:
        with tarfile.open(archive, 'w:gz') as out:
            for asset, name in assets:
                out.add(asset, arcname=name)
    digest = hashlib.sha256(archive.read_bytes()).hexdigest()
    (target / (archive.name + '.sha256')).write_text(digest + '  ' + archive.name + '\n', encoding='ascii')


if __name__ == '__main__':
    main()
