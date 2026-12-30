"""Build deterministic archives from an allowlist. No models, credentials, logs or host binaries."""
import gzip
import hashlib
import io
from pathlib import Path
import tarfile
import zipfile

ROOT = Path(__file__).resolve().parent
OUT = ROOT / "dist"
VERSION = "1.0.0"
CLIENT = (
    "voice-desk", "LINUX.md", "web/index.html", "web/mark.svg", "web/icon-192.png",
    "web/icon-512.png", "web/horizon.svg", "web/desk.webmanifest", "web/worker.js",
    "web/desk.js", "web/desk.css",
)
FULL = CLIENT + (
    "README.md", "DEVICE.md", "TESTING.md", "Start Voice Desk.command",
    "assistant.swift", "desk.py", "engine.py", "release.py",
    "assets/voice-desk.png", "tests/test_desk.py", "tests/test_launcher.py",
    "tests/WebKitCheck.swift", "tests/screen.cjs", "tests/link.cjs", "tests/offline.cjs",
    "tests/kiosk.cjs",
)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def source_files(names):
    files = {}
    for relative in sorted(names):
        source = ROOT / relative
        if source.is_symlink() or source.resolve() != source or not source.is_file():
            raise ValueError(f"Expected a regular project file: {relative}")
        files[relative] = source.read_bytes()
    files["SHA256SUMS"] = "".join(f"{digest(data)}  {path}\n" for path, data in files.items()).encode()
    return files


def mode(name):
    return 0o755 if name == "voice-desk" or name.endswith(".command") else 0o644


def build_zip(name, files):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as bundle:
        for path, data in files.items():
            member = zipfile.ZipInfo(f"{name}/{path}", (2026, 12, 28, 0, 0, 0))
            member.create_system = 3
            member.external_attr = (0o100000 | mode(path)) << 16
            bundle.writestr(member, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    buf.seek(0)
    with zipfile.ZipFile(buf) as bundle:
        if bundle.testzip() is not None or len(bundle.namelist()) != len(files):
            raise ValueError("ZIP integrity error")
        for path, data in files.items():
            member = bundle.getinfo(f"{name}/{path}")
            if bundle.read(member) != data or member.external_attr >> 16 & 0o777 != mode(path):
                raise ValueError(f"ZIP mismatch at {path}")
    return buf.getvalue()


def build_tar(name, files):
    buf = io.BytesIO()
    with gzip.GzipFile(fileobj=buf,mode="wb",mtime=0) as compressed:
        with tarfile.open(mode="w",fileobj=compressed,format=tarfile.USTAR_FORMAT) as bundle:
            for path,data in files.items():
                member = tarfile.TarInfo(f"{name}/{path}")
                member.mode, member.size = mode(path), len(data)
                member.mtime = 1798416000
                bundle.addfile(member, io.BytesIO(data))
    buf.seek(0)
    with tarfile.open(mode="r:gz",fileobj=buf) as bundle:
        if len(bundle.getnames()) != len(files):
            raise ValueError("TAR integrity error")
        for path,data in files.items():
            member = bundle.getmember(f"{name}/{path}")
            if not member.isfile() or member.mode != mode(path) or bundle.extractfile(member).read() != data:
                raise ValueError(f"TAR mismatch at {path}")
    return buf.getvalue()


def write(name, data):
    archive = OUT / name
    sha = digest(data)
    archive.write_bytes(data)
    if digest(archive.read_bytes()) != sha:
        raise ValueError("Archive write verification failed")
    (OUT / (name + ".sha256")).write_text(f"{sha}  {name}\n", encoding="ascii")
    print(f"{name} ({len(data):,} bytes)  {sha}")


if __name__ == "__main__":
    OUT.mkdir(exist_ok=True)
    full, linux = f"Voice-Desk-{VERSION}", f"Voice-Desk-Linux-{VERSION}"
    write(linux+".tar.gz",build_tar(linux,source_files(CLIENT)))
    write(full+".zip",build_zip(full,source_files(FULL)))
