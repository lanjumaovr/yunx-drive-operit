#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
"""Fetch pinned third-party DEX build tools; never bundle them in the release."""
import base64
import hashlib
import io
from pathlib import Path
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parent
GOOGLE = 'https://dl.google.com/dl/android/maven2/'
R8 = '58366f77067207c39a17d469de7b05701d2877212a9c55201bcb0af43e59e903'
ANDROID = 'd20853d289a5161d9cf1c1268d7923076487d4fa68c970b0733e2d5a0ccfc3c5'
WEBKIT = 'b03291b19348fdb4e7c5a97b316a19d71a583f45e68fd2b9ea2ea0a867e25cad'
WEBKIT_AAR = '18a0a51ad129e0c8563f031d46c8a7e61169f56ae84e562a0d75686941262111'
ACTIVITY = '376bd08f448ef00c4c1fdc545d69c421aa0f536c5fa8c5caba8b318ed76d39b5'
ACTIVITY_AAR = 'ecc119262530a6e2f9f373207e472d476306bed3d4b216fe61b1ea42e3bef688'
AOSP = ('https://android.googlesource.com/platform/prebuilts/sdk/+/'
        '3af7c93524be6f51e092b87b17f009f13ee98b43/28/public/android.jar?format=TEXT')


def download(url):
    """Retrieve a public HTTPS artifact with bounded retry and timeout."""
    return subprocess.check_output(['curl', '-fLsS', '--proto', '=https', '--proto-redir', '=https',
                                    '--retry', '1', '--max-time', '60', url], timeout=130)


def verify(data, expected, name):
    """Reject artifacts whose bytes do not match the pinned build inputs."""
    if hashlib.sha256(data).hexdigest() != expected:
        raise ValueError(f'SHA-256 mismatch: {name}')
    return data


def aar_classes(path, expected):
    """Check the entire published AAR, then extract just its class JAR for compilation."""
    aar = verify(download(GOOGLE + path), expected, path)
    with zipfile.ZipFile(io.BytesIO(aar)) as archive:
        return archive.read('classes.jar')


def ensure(relative, expected, source):
    """Reuse valid local artifacts, otherwise verify before installing replacements."""
    path = ROOT / relative
    if path.is_file() and hashlib.sha256(path.read_bytes()).hexdigest() == expected:
        print(f'OK (cached): {relative}', flush=True)
        return
    data = verify(source(), expected, relative)
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix('.tmp')
    tmp.write_bytes(data)
    tmp.replace(path)
    print(f'OK (downloaded): {relative}', flush=True)


if __name__ == '__main__':
    ensure('.work/r8.jar', R8, lambda: download(GOOGLE + 'com/android/tools/r8/8.7.18/r8-8.7.18.jar'))
    ensure('.work/ui/android.jar', ANDROID, lambda: base64.b64decode(b''.join(download(AOSP).split()), validate=True))
    ensure('.work/ui/webkit.jar', WEBKIT, lambda: aar_classes('androidx/webkit/webkit/1.12.1/webkit-1.12.1.aar', WEBKIT_AAR))
    ensure('.work/ui/activity.jar', ACTIVITY, lambda: aar_classes('androidx/activity/activity/1.8.2/activity-1.8.2.aar', ACTIVITY_AAR))
