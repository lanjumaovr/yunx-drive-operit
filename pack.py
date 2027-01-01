#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
"""Build release archives from explicit lists, never from the working tree recursively."""
import hashlib
import json
import os
from pathlib import Path
import zipfile

ROOT = Path(__file__).resolve().parent
# 2026-12-31: both archives ship identical corresponding source, without host SDK files.
SOURCE = (
    'manifest.json', 'README.md', 'LICENSE', 'NOTICE.md', 'tsconfig.json',
    'build.sh', 'pack.py', 'fetch-build-deps.py', 'make-logo.py',
    'src/host-api.d.ts', 'src/main.ts', 'src/screen.ts', 'src/service.ts', 'src/share.ts', 'src/tools.ts',
    'native/Engine.java', 'native/Spaces.java', 'native/Login.java', 'native/Account.java',
    'native/Identity.java', 'native/Portable.java', 'native/Downloads.java', 'native/SessionReset.java',
    'tests/PortableTest.java', 'tests/LanzouRegression.java', 'tests/SessionResetTest.java', 'tests/run.cjs',
    'tests/EngineRegression.java', 'tests/engine/android/content/Context.java',
    'tests/engine/app/operit/yunx/v1/Downloads.java',
)
RUNTIME = (
    'dist/main.js', 'dist/screen.js', 'dist/service.js', 'dist/share.js', 'dist/tools.js',
    'assets/drive.dex', 'assets/logo.png',
)


def sha256(path):
    """Return the release artifact's content digest."""
    return hashlib.sha256(path.read_bytes()).hexdigest()


def archive(name, files):
    """Write a deterministic ZIP, verify every entry, and atomically publish it."""
    output = ROOT / name
    tmp = ROOT / '.work' / (name + '.tmp')
    contents = {}
    for relative in files:
        local = ROOT / relative
        if local.is_symlink() or local.resolve() != local or not local.is_file():
            raise ValueError(f'Invalid release input: {relative}')
        data = local.read_bytes()
        if not data:
            raise ValueError(f'Empty release input: {relative}')
        contents[relative] = data
    with zipfile.ZipFile(tmp, 'w') as out:
        for relative, data in contents.items():
            out.writestr(zipfile.ZipInfo(relative, (2026, 1, 1, 0, 0, 0)), data,
                         compress_type=zipfile.ZIP_DEFLATED)
    with zipfile.ZipFile(tmp) as out:
        if out.testzip() or out.namelist() != list(files) or any(out.read(k) != v for k, v in contents.items()):
            raise ValueError(f'Archive verification failed: {name}')
    os.replace(tmp, output)
    print(f'OK: {name}, {len(files)} files, {output.stat().st_size} bytes, {sha256(output)}')
    return output


def main():
    """Check release structure and produce ToolPkg, source ZIP and checksums."""
    manifest = json.loads((ROOT / 'manifest.json').read_text(encoding='utf-8'))
    assert manifest['toolpkg_id'] == 'yunx_drive'
    assert manifest['subpackages'][0]['id'] == 'yunx_drive_tools'
    for ref in [manifest['main'], manifest['subpackages'][0]['entry'], *(r['path'] for r in manifest['resources'])]:
        assert ref in RUNTIME, ref
    dex = (ROOT / 'assets/drive.dex').read_bytes()
    if not dex.startswith(b'dex\n') or any(
        symbol not in dex for symbol in (b'Lapp/operit/yunx/login/Login;', b'Lapp/operit/yunx/login/SessionReset;')
    ):
        raise ValueError('Missing v1.3.8 native classes. Run: bash build.sh --rebuild-dex')
    (ROOT / '.work').mkdir(exist_ok=True)
    pkg = archive('yunx_drive.toolpkg', SOURCE + RUNTIME)
    source = archive(f"yunx_drive-v{manifest['version']}-agpl-source.zip", SOURCE)
    for output in (pkg, source):
        output.with_suffix(output.suffix + '.sha256').write_text(f'{sha256(output)}  {output.name}' + chr(10), encoding='utf-8')


if __name__ == '__main__':
    main()