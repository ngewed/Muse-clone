"""Impor akun dari file sinkronisasi ngewed clone (ngewed-sync.json).

Format file (v1, Android dan PC sama persis):

  {"app": "ngewed clone", "syncVersion": 1, "exportedAt": "...",
   "exportedFrom": "android" | "pc",
   "accounts": [{"service": "Muse AI", "account": "1 Muse AI",
     "favorite": true,
     "cookies": [{"domain": ".muse.ai", "name": "hatch_sess",
       "value": "...", "path": "/", "secure": true, "httpOnly": true}]}]}

Hanya akun service "Muse AI" yang dipakai; layanan lain (Threads,
Instagram, dsb.) diabaikan. Untuk tiap akun Muse AI dibangun satu
payload POST /admin/accounts:

  {"label": "<nama akun di clone>", "cookies": {"nama": "nilai", ...},
   "expires": {"nama": <epoch detik>, ...}}

Aturan pencocokan cookie sama dengan deploy/termux/import_cookies.py
(muse_cookies): domain harus muse.ai (awalan "." diabaikan) dan path
harus prefiks dari "/api/session"; kalau ada nama yang sama di dua
path, path terpanjang yang menang.

Expiry: file sync Android TIDAK menyimpan expiry, jadi expires kosong
dan server memperkirakan umur akun (hatch_vml ~2 hari, lihat store).
File sync PC kadang membawa "expirationDate" (detik epoch); yang masih
berlaku ikut ditulis, yang sudah lewat dibuang.

Cookie inti: hanya "hatch_sess" yang wajib (ESSENTIAL_COOKIES di
store.py). "hatch_vml" itu token workspace opsional. Akun tanpa
hatch_sess TIDAK diimpor karena tidak bisa generate.

KEAMANAN: modul ini TIDAK PERNAH mencetak atau mengembalikan nilai
cookie — hanya label akun, status, dan jumlah cookie. Alasan penolakan
hanya menyebut nama cookie inti, bukan nilainya.
"""

from __future__ import annotations

import json
import time

ESSENTIAL = ("hatch_sess",)
MUSE_SERVICE_NAMES = {"muse ai", "muse", "muse.ai"}
MUSE_DOMAIN = "muse.ai"
SESSION_PATH = "/api/session"


def _is_muse_cookie(c: dict) -> bool:
    """Domain muse.ai + path prefiks /api/session (aturan import_cookies.py)."""
    domain = str(c.get("domain") or "").lstrip(".")
    if domain != MUSE_DOMAIN:
        return False
    path = str(c.get("path") or "/")
    probe = path.rstrip("/") or "/"
    return SESSION_PATH.startswith(probe)


def _muse_cookies(raw_cookies, now: int | None = None):
    """Saring cookie muse.ai dari satu akun clone.

    Return (cookies {nama: nilai}, expires {nama: epoch}, dropped [nama]):
    path terpanjang menang untuk nama yang sama; expirationDate yang
    sudah lewat dibuang.
    """
    now = int(now if now is not None else time.time())
    cands = [c for c in (raw_cookies or []) if isinstance(c, dict)
             and (c.get("name") or "").strip() and _is_muse_cookie(c)]
    cands.sort(key=lambda c: -len(str(c.get("path") or "/")))
    cookies, expires, dropped = {}, {}, []
    for c in cands:
        name = str(c["name"]).strip()
        if name in cookies:
            continue
        cookies[name] = c.get("value") or ""
        exp = c.get("expirationDate")
        if isinstance(exp, (int, float)) and exp > 0:
            if int(exp) > now:
                expires[name] = int(exp)
            else:
                dropped.append(name)
    return cookies, expires, dropped


def parse_sync_document(doc):
    """Parse isi ngewed-sync.json (dict hasil json.loads, atau teks JSON).

    Return list akun (dict). Raise ValueError dengan pesan yang aman
    ditampilkan ke pemanggil.
    """
    if isinstance(doc, (bytes, bytearray)):
        try:
            doc = doc.decode("utf-8")
        except UnicodeDecodeError:
            raise ValueError("file bukan JSON yang valid")
    if isinstance(doc, str):
        text = doc.strip()
        if not text:
            raise ValueError("file kosong")
        try:
            doc = json.loads(text)
        except json.JSONDecodeError:
            raise ValueError("file bukan JSON yang valid")
    if not isinstance(doc, dict):
        raise ValueError("format tidak dikenali (bukan objek JSON)")
    if doc.get("app") and doc.get("app") != "ngewed clone":
        raise ValueError("file ini bukan file sinkronisasi ngewed clone")
    if doc.get("syncVersion") is not None and doc.get("syncVersion") != 1:
        raise ValueError(
            f"versi sinkronisasi {doc.get('syncVersion')} tidak didukung "
            "(impor ini memakai v1)")
    if doc.get("syncVersion") is None and doc.get("version") not in (1, None):
        raise ValueError("format export lama yang tidak dikenali")
    accounts = doc.get("accounts")
    if not isinstance(accounts, list):
        raise ValueError("file tidak berisi daftar akun")
    return accounts


def build_sync_payloads(accounts):
    """Bangun payload per akun Muse AI.

    Return (payloads, report, ignored_non_muse):
      payloads: [{"label", "cookies", "expires"}] untuk akun siap impor,
                berurutan sama dengan entri report berstatus "ok";
      report:   [{"label", "status", "reason"}] untuk SEMUA akun Muse AI
                yang ditemukan. Status: "ok" (siap impor), "incomplete"
                (tanpa hatch_sess), "empty" (tanpa cookie muse.ai).
                "reason" kosong untuk "ok"; tidak pernah berisi nilai cookie.
      ignored_non_muse: jumlah akun service lain yang dilewati.
    """
    payloads, report = [], []
    ignored = 0
    seen_labels: dict[str, int] = {}
    for entry in accounts:
        if not isinstance(entry, dict):
            ignored += 1
            continue
        service = str(entry.get("service") or "").strip().lower()
        if service not in MUSE_SERVICE_NAMES:
            ignored += 1
            continue  # layanan lain (Threads, IG, ...) bukan urusan server ini
        label = str(entry.get("account") or "").strip() or "muse-?"
        # Label duplikat: bedakan supaya tidak tertukar di server.
        if label in seen_labels:
            seen_labels[label] += 1
            label = f"{label} ({seen_labels[label]})"
        else:
            seen_labels[label] = 1
        cookies, expires, dropped = _muse_cookies(entry.get("cookies"))
        if not cookies:
            report.append({"label": label, "status": "empty",
                           "reason": "tidak ada cookie muse.ai di akun ini"})
            continue
        missing = [n for n in ESSENTIAL if n not in cookies]
        if missing:
            report.append({"label": label, "status": "incomplete",
                           "reason": "cookie inti hatch_sess tidak ada "
                                     "di akun ini"})
            continue
        report.append({"label": label, "status": "ok", "reason": ""})
        payloads.append({"label": label, "cookies": cookies,
                         "expires": expires})
    return payloads, report, ignored


if __name__ == "__main__":
    # Self-check (dijalankan: python sync_import.py --selftest).
    import sys
    if sys.argv[1:] == ["--selftest"]:
        doc = {"app": "ngewed clone", "syncVersion": 1, "accounts": [
            {"service": "Muse AI", "account": "1 Muse AI", "cookies": [
                {"domain": ".muse.ai", "name": "hatch_sess", "value": "root",
                 "path": "/", "secure": True, "httpOnly": True},
                {"domain": "muse.ai", "name": "hatch_sess", "value": "deep",
                 "path": "/api", "secure": True, "httpOnly": True},
                {"domain": ".muse.ai", "name": "hatch_vml", "value": "v",
                 "path": "/api/session", "expirationDate": 9999999999},
                {"domain": "evil.ai", "name": "hatch_sess", "value": "x",
                 "path": "/"},
                {"domain": ".muse.ai", "name": "old", "value": "x",
                 "path": "/api/session", "expirationDate": 100},
            ]},
            {"service": "Muse AI", "account": "2 Muse AI", "cookies": [
                {"domain": ".muse.ai", "name": "hatch_vml", "value": "v",
                 "path": "/api/session"},
            ]},
            {"service": "Threads", "account": "t", "cookies": []},
        ]}
        accs = parse_sync_document(doc)
        p, r, ign = build_sync_payloads(accs)
        assert len(p) == 1 and len(r) == 2 and ign == 1, (p, r, ign)
        assert p[0]["cookies"] == {"hatch_sess": "deep", "hatch_vml": "v",
                                   "old": "x"}, p
        assert p[0]["expires"] == {"hatch_vml": 9999999999}, p
        assert r[0]["status"] == "ok" and r[1]["status"] == "incomplete", r
        try:
            parse_sync_document({"app": "lain", "accounts": []})
        except ValueError:
            pass
        else:
            raise AssertionError("app lain harus ditolak")
        print("selftest ok")
        sys.exit(0)
    print("Pakai: python sync_import.py --selftest")
    sys.exit(1)
