#!/usr/bin/env python3
"""Sends the Mac Sade IPTV source (+ favorites, country overrides) to the TV app via adb.

Secrets are never printed: the payload goes to adb's argv only (local process + device shell).
Usage: mac-aktar.py [--dry-run]   (ANDROID_SERIAL selects the device)
"""
import base64, ctypes, hashlib, hmac, json, os, plistlib, subprocess, sys

STATE = os.path.expanduser("~/Library/Application Support/Sade IPTV/channels.sip")
PACKAGE = "local.sade.iptv"


def keychain_key() -> bytes:
    out = subprocess.run(["security", "find-generic-password", "-s", "local.sade.iptv", "-a", "cache-key-v1", "-w"],
                         capture_output=True)
    if out.returncode != 0:
        sys.exit("Anahtar Zinciri anahtarı okunamadı (izin verilmedi mi?).")
    raw = out.stdout.rstrip(b"\n")
    if len(raw) == 128:
        try:
            return bytes.fromhex(raw.decode())
        except ValueError:
            pass
    if len(raw) != 64:
        sys.exit("Anahtar beklenen uzunlukta değil.")
    return raw


def aes_cbc_decrypt(key: bytes, iv: bytes, data: bytes) -> bytes:
    cc = ctypes.CDLL("/usr/lib/libSystem.B.dylib")
    out = ctypes.create_string_buffer(len(data) + 16)
    moved = ctypes.c_size_t(0)
    # kCCDecrypt=1, kCCAlgorithmAES=0, kCCOptionPKCS7Padding=1
    rc = cc.CCCrypt(1, 0, 1, key, ctypes.c_size_t(32), iv, data, ctypes.c_size_t(len(data)),
                    out, ctypes.c_size_t(len(out)), ctypes.byref(moved))
    if rc != 0:
        sys.exit("Şifre çözme başarısız.")
    return out.raw[:moved.value]


def unseal(sealed: bytes, key: bytes) -> bytes:
    if len(sealed) < 68 or sealed[:4] != b"SIP1":
        sys.exit("Kayıt biçimi tanınmadı.")
    body, tag = sealed[:-32], sealed[-32:]
    if not hmac.compare_digest(hmac.new(key[32:], body, hashlib.sha256).digest(), tag):
        sys.exit("Kayıt doğrulanamadı (anahtar uyuşmuyor).")
    return aes_cbc_decrypt(key[:32], body[4:20], body[20:])


def defaults() -> dict:
    out = subprocess.run(["defaults", "export", PACKAGE, "-"], capture_output=True)
    return plistlib.loads(out.stdout) if out.returncode == 0 and out.stdout else {}


def main():
    state = json.loads(unseal(open(STATE, "rb").read(), keychain_key()))
    source = state["source"]
    prefs = defaults()
    payload = {
        "source": source,
        "favorites": list(prefs.get("favorites", [])),
        "overrides": dict(prefs.get("countryOverrides", {})),
    }
    print(f"Kaynak türü: {source.get('type')} · adı: {source.get('name', '')} · "
          f"{len(state.get('channels', []))} kanal (Mac önbelleği) · "
          f"{len(payload['favorites'])} favori · {len(payload['overrides'])} ülke düzeltmesi")
    if source.get("type") == "file":
        sys.exit("M3U dosya kaynağı henüz aktarılamıyor.")
    if "--dry-run" in sys.argv:
        return
    blob = base64.b64encode(json.dumps(payload).encode()).decode()
    rc = subprocess.run(["adb", "shell", "am", "start", "-W", "-n", f"{PACKAGE}/.ImportActivity",
                         "--es", "payload", blob], capture_output=True, text=True)
    ok = rc.returncode == 0 and "Error" not in rc.stdout and "Exception" not in rc.stderr
    print("TV'ye gönderildi." if ok else "Gönderilemedi:\n" + rc.stdout[-400:] + rc.stderr[-400:])


if __name__ == "__main__":
    main()
