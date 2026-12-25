"""Build a platform-specific image of the complete shaded JAR using traced metadata."""
import os
import shutil
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TARGET = ROOT / 'target'
METADATA = TARGET / 'native-metadata'


def main():
    if not METADATA.is_dir() or not any(METADATA.glob('*.json')):
        raise SystemExit('Run tools/native_smoke.py --trace first; no reflection/JNI metadata found.')
    native_image = shutil.which('native-image')
    if not native_image:
        raise SystemExit('GraalVM Native Image is not installed or not on PATH.')
    subprocess.run([native_image, '--version'], check=True)
    subprocess.run([native_image, '--no-fallback', '-H:ConfigurationFileDirectories=' + str(METADATA),
                    '-H:IncludeResources=schema/.*|source/.*', '-jar', str(TARGET / 'ea-generator.jar'),
                    '-o', str(TARGET / 'ea-gen')], cwd=str(ROOT), check=True)


if __name__ == '__main__':
    main()
