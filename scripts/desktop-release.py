"""Terbitkan ClipMI desktop ke repo publik clipmi-desktop-releases (dibaca DesktopUpdater di aplikasi).

Pemakaian (Git Bash, root repo ini):
    /d/dev/msys64/ucrt64/bin/python3.exe -I scripts/desktop-release.py <id-run-CI> "Yang baru: ..."

Langkah:
1. Unduh artifact run workflow Desktop (ClipMI-windows, ClipMI-mac-intel, ClipMI-mac-arm64) ke dist/desktop-<versi>/.
2. Cocokkan SHA-256 setiap pemasang dengan file .sha256 buatan CI.
3. Buat GitHub Release `v<versi>` di AndreLimaiDev/clipmi-desktop-releases dengan .msi dan dua .dmg; catatan rilis berisi
   "Yang baru" lalu baris "<sha256>  <nama file>" (aplikasi memakainya untuk memeriksa unduhan dan menyembunyikannya).
4. Unduh lagi aset yang terbit dan cocokkan SHA-256-nya.

Butuh gh CLI yang sudah login.
"""
import hashlib
import os
import re
import shutil
import subprocess
import sys
import tempfile

REPO = "AndreLimaiDev/clipmi-desktop-releases"
CODE_REPO = "AndreLimaiDev/clipmi-android"
GH = "C:/Program Files/GitHub CLI/gh.exe"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def run(*args, capture=False):
    print("+", " ".join(args))
    result = subprocess.run(args, check=True, capture_output=capture, text=capture)
    return result.stdout if capture else None


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main():
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    run_id = sys.argv[1]
    news = sys.argv[2] if len(sys.argv) > 2 else ""

    tmp = tempfile.mkdtemp(prefix="clipmi-desktop-")
    run(GH, "run", "download", run_id, "-R", CODE_REPO, "-D", tmp)
    installers = []
    for folder, _, files in os.walk(tmp):
        for name in files:
            if name.endswith((".msi", ".dmg")):
                installers.append(os.path.join(folder, name))
    if not installers:
        sys.exit("Tidak ada .msi/.dmg di artifact run ini.")

    versions = {re.match(r"ClipMI-(\d+\.\d+\.\d+)(-mac-(intel|arm64))?\.(msi|dmg)$", os.path.basename(p)).group(1) for p in installers}
    if len(versions) != 1:
        sys.exit(f"Versi pemasang tidak sama: {versions}")
    version = versions.pop()

    dist = os.path.join(ROOT, "dist", f"desktop-{version}")
    os.makedirs(dist, exist_ok=True)
    lines = []
    for path in sorted(installers):
        name = os.path.basename(path)
        expected = open(path + ".sha256", encoding="utf-8").read().split()[0].lower()
        actual = sha256(path)
        if actual != expected:
            sys.exit(f"SHA-256 {name} tidak cocok dengan CI: {actual} != {expected}")
        shutil.copy2(path, os.path.join(dist, name))
        lines.append(f"{actual}  {name}")
        print(f"OK {name} {actual}")

    notes = (news.strip() + "\n\n" if news.strip() else "") + (
        "Windows: unduh .msi lalu buka (SmartScreen: More info › Run anyway).\n"
        "Mac: pilih sesuai chip (menu Apple › Tentang Mac Ini): Apple M1–M4 → -mac-arm64.dmg, Intel → -mac-intel.dmg. "
        "Seret ClipMI ke Applications, lalu klik kanan › Open (macOS 15+: Pengaturan Sistem › Privasi & Keamanan › Tetap Buka).\n\n"
        "SHA-256:\n" + "\n".join(lines) + "\n"
    )
    notes_file = os.path.join(dist, "catatan.md")
    with open(notes_file, "w", encoding="utf-8") as f:
        f.write(notes)

    files = [os.path.join(dist, os.path.basename(p)) for p in sorted(installers)]
    run(GH, "release", "create", f"v{version}", "-R", REPO, "--title", f"ClipMI desktop {version}", "--notes-file", notes_file, *files)

    # Periksa aset yang benar-benar terbit.
    check = tempfile.mkdtemp(prefix="clipmi-desktop-check-")
    run(GH, "release", "download", f"v{version}", "-R", REPO, "-D", check)
    for line in lines:
        digest, name = line.split("  ")
        actual = sha256(os.path.join(check, name))
        print(("OK  " if actual == digest else "BEDA") + f" terbit {name} {actual}")
        if actual != digest:
            sys.exit("Aset yang terbit tidak cocok!")
    shutil.rmtree(tmp, ignore_errors=True)
    shutil.rmtree(check, ignore_errors=True)
    print(f"Selesai: https://github.com/{REPO}/releases/tag/v{version}")


if __name__ == "__main__":
    main()
