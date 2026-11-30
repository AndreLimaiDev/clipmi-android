"""Terbitkan ClipMI desktop ke repo publik clipmi-desktop-releases (dibaca DesktopUpdater di aplikasi).

Pemakaian (Git Bash, root repo ini):
    /d/dev/msys64/ucrt64/bin/python3.exe -I scripts/desktop-release.py <id-run-CI> "Yang baru: ..."

Langkah:
1. Unduh artifact run workflow Desktop (ClipMI-windows, ClipMI-mac-intel, ClipMI-mac-arm64) satu per satu (curl, bisa
   dilanjutkan bila macet) lalu salin pemasangnya ke dist/desktop-<versi>/.
2. Cocokkan SHA-256 setiap pemasang dengan file .sha256 buatan CI.
3. Buat GitHub Release `v<versi>` (draft dulu, unggah per file dengan percobaan ulang, lalu publikasikan) di
   AndreLimaiDev/clipmi-desktop-releases dengan .msi dan dua .dmg; catatan rilis berisi
   "Yang baru" lalu baris "<sha256>  <nama file>" (aplikasi memakainya untuk memeriksa unduhan dan menyembunyikannya).
4. Cocokkan SHA-256 aset yang terbit (dihitung server GitHub) dengan SHA-256 buatan CI.

Butuh gh CLI yang sudah login.
"""
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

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


def download_artifacts(run_id, tmp):
    """Unduh artifact run satu per satu lewat curl yang bisa dilanjutkan (-C -).

    `gh run download` (±580 MB sekaligus) bisa macet tanpa batas waktu dan mengulang dari nol. Di sini unduhan yang
    melambat di bawah 20 KB/s selama 30 detik dihentikan lalu dilanjutkan dari byte terakhir, sampai 20 kali. Token gh
    hanya dikirim ke api.github.com (curl tidak meneruskannya ke alamat penyimpanan setelah redirect) dan tidak dicetak.
    """
    listing = json.loads(run(GH, "api", f"repos/{CODE_REPO}/actions/runs/{run_id}/artifacts", capture=True))
    token = subprocess.run([GH, "auth", "token"], check=True, capture_output=True, text=True).stdout.strip()
    for artifact in listing["artifacts"]:
        name = artifact["name"]
        url = f"https://api.github.com/repos/{CODE_REPO}/actions/artifacts/{artifact['id']}/zip"
        zip_path = os.path.join(tmp, name + ".zip")
        print(f"Unduh {name} ({artifact['size_in_bytes'] // 1048576} MB)")
        for attempt in range(1, 21):
            subprocess.run([
                "curl", "-sS", "-L", "-C", "-", "--speed-limit", "20000", "--speed-time", "30", "--retry", "3",
                "-H", f"Authorization: Bearer {token}", "-o", zip_path, url,
            ])
            try:
                with zipfile.ZipFile(zip_path) as archive:
                    if archive.testzip() is None:
                        archive.extractall(os.path.join(tmp, name))
                        break
            except (zipfile.BadZipFile, FileNotFoundError):
                pass
            size = os.path.getsize(zip_path) if os.path.exists(zip_path) else 0
            print(f"  belum lengkap ({size // 1048576} MB), dilanjutkan (percobaan {attempt + 1})…")
        else:
            sys.exit(f"Artifact {name} gagal diunduh.")
        os.remove(zip_path)


def main():
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    run_id = sys.argv[1]
    news = sys.argv[2] if len(sys.argv) > 2 else ""

    tmp = tempfile.mkdtemp(prefix="clipmi-desktop-")
    download_artifacts(run_id, tmp)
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
    # Draft dulu (tidak terlihat aplikasi dan tim), lalu unggah per file dengan percobaan ulang: unggahan ±200 MB bisa
    # terputus ("Connection was reset", HTTP 408). Dipublikasikan setelah semua aset masuk dan SHA-256-nya cocok.
    tag = f"v{version}"
    run(GH, "release", "create", tag, "-R", REPO, "--title", f"ClipMI desktop {version}", "--notes-file", notes_file, "--draft")
    for path in files:
        for attempt in range(1, 7):
            if subprocess.run([GH, "release", "upload", tag, path, "-R", REPO, "--clobber"]).returncode == 0:
                break
            print(f"Unggah {os.path.basename(path)} gagal (percobaan {attempt}), diulang…")
        else:
            sys.exit(f"Unggah {os.path.basename(path)} gagal; rilis masih draft, ulangi skrip ini.")

    # Periksa aset yang benar-benar terbit: SHA-256 hitungan server GitHub (field "digest"), tanpa mengunduh ulang.
    # Rilis draft tidak bisa dicari lewat tag, jadi dicari di daftar rilis.
    releases = json.loads(run(GH, "api", f"repos/{REPO}/releases", capture=True))
    published = next(r for r in releases if r["tag_name"] == tag)
    digests = {asset["name"]: (asset.get("digest") or "").removeprefix("sha256:") for asset in published["assets"]}
    for line in lines:
        digest, name = line.split("  ")
        actual = digests.get(name, "")
        print(("OK  " if actual == digest else "BEDA") + f" terbit {name} {actual}")
        if actual != digest:
            sys.exit("Aset yang terbit tidak cocok! Rilis masih draft.")
    run(GH, "release", "edit", tag, "-R", REPO, "--draft=false", "--latest")
    shutil.rmtree(tmp, ignore_errors=True)
    print(f"Selesai: https://github.com/{REPO}/releases/tag/v{version}")


if __name__ == "__main__":
    main()
