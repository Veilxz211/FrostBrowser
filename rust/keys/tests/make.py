"""Makes a profile as Zen leaves it, with Mozilla's own library (libnss3) doing the locking.

make.py <folder> --key des|aes [--word <primary password>] [--newer]
"""
import argparse, base64, ctypes, ctypes.util, json, os, shutil, sqlite3, struct, subprocess, sys

a = argparse.ArgumentParser(); a.add_argument("dir"); a.add_argument("--key", default="aes"); a.add_argument("--word", default=""); a.add_argument("--newer", action="store_true"); a = a.parse_args()
prof = os.path.join(a.dir, "zen", "Profiles", "ab12cd34.Default (release)"); os.makedirs(prof)
with open(os.path.join(a.dir, "zen", "profiles.ini"), "w") as f: f.write("[Install1]\nDefault=Profiles/ab12cd34.Default (release)\nLocked=1\n\n[Profile0]\nName=Default (release)\nIsRelative=1\nPath=Profiles/ab12cd34.Default (release)\nDefault=1\n\n[General]\nVersion=2\n")

class Item(ctypes.Structure): _fields_ = [("type", ctypes.c_int), ("data", ctypes.c_void_p), ("len", ctypes.c_uint)]
nss = ctypes.CDLL(ctypes.util.find_library("nss3") or "libnss3.so"); P = ctypes.c_void_p
for n in ["PK11_GetInternalKeySlot", "PK11_TokenKeyGenWithFlags", "PK11_KeyGen", "PK11_TokenKeyGen"]: getattr(nss, n).restype = P
def ok(r): assert r == 0, f"NSS says {nss.PORT_GetError()}"
ok(nss.NSS_InitReadWrite(("sql:" + prof).encode()))
slot = P(nss.PK11_GetInternalKeySlot())
ok(nss.PK11_InitPin(slot, None, b""))
def item(b): buf = ctypes.create_string_buffer(b, len(b)); i = Item(0, ctypes.cast(buf, P), len(b)); i.keep = buf; return i
DES, AES = 0x133, 0x1082
def lock(s, how):
    out, none, data = Item(0, None, 0), Item(0, None, 0), item(s.encode())
    if how == DES: ok(nss.PK11SDR_Encrypt(ctypes.byref(none), ctypes.byref(data), ctypes.byref(out), None))
    else: return base64.b64encode(newer(s.encode())).decode()
    return base64.b64encode(ctypes.string_at(out.data, out.len)).decode()
def newer(s):
    "PK11SDR_EncryptWithMechanism, which the library of this system may not have yet: the default key's name, but AES."
    global sdr
    name, iv = b"\xf8" + bytes(14) + b"\x01", os.urandom(16)
    if sdr is None: sdr = P(nss.PK11_TokenKeyGen(slot, ctypes.c_ulong(AES), None, 32, ctypes.byref(item(name)), 1, None)); assert sdr.value
    n = 16 - len(s) % 16; s += bytes([n]) * n
    out, got = ctypes.create_string_buffer(len(s) + 16), ctypes.c_uint()
    ok(nss.PK11_Encrypt(sdr, ctypes.c_ulong(AES), ctypes.byref(item(iv)), out, ctypes.byref(got), len(s) + 16, s, len(s)))
    def der(tag, b): return bytes([tag]) + (bytes([len(b)]) if len(b) < 128 else bytes([0x81, len(b)])) + b
    return der(0x30, der(4, name) + der(0x30, der(6, bytes.fromhex("60864801650304012a")) + der(4, iv)) + der(4, out.raw[:got.value]))
sdr = None

T = 1_700_000_000_000
logins = [("http://127.0.0.1:8765", "ola", "Zażółć gęślą jaźń 🐝"), ("https://accounts.google.com", "ola@example.com", "tajne-1"), ("https://github.com", "", "sam klucz"), ("https://github.com", "ola", "x" * 40), ("chrome://FirefoxAccounts", "uid", "{}")]
how = {"des": DES, "aes": AES}[a.key]
rows = [dict(id=i, hostname=o, httpRealm=None, formSubmitURL="", usernameField="", passwordField="", encryptedUsername=lock(n, how), encryptedPassword=lock(p, how), guid="{%d}" % i, encType=1, timeCreated=T, timeLastUsed=T + i * 1000, timePasswordChanged=T + i * 1000, timesUsed=1) for i, (o, n, p) in enumerate(logins)]
rows.append(dict(rows[0], hostname="https://zepsute.example", encryptedPassword="AAAA"))

if a.newer:
    # a key of its own under a name, and every row locked with it
    from ctypes import byref
    key = P(nss.PK11_TokenKeyGen(slot, ctypes.c_ulong(0x1080), None, 32, None, 1, None)); assert key.value
    ok(nss.PK11_SetSymKeyNickname(key, b"as-logins-key"))
    # the library doesn't give the key away, so it does the locking too
    class Gcm(ctypes.Structure): _fields_ = [("iv", P), ("ivlen", ctypes.c_ulong), ("ivbits", ctypes.c_ulong), ("aad", P), ("aadlen", ctypes.c_ulong), ("tagbits", ctypes.c_ulong)]
    b64 = lambda b: base64.urlsafe_b64encode(b).decode().rstrip("=")
    def jwe(s):
        head, iv, data = b64(b'{"alg":"dir","enc":"A256GCM"}'), os.urandom(12), s.encode()
        ivb, aad = ctypes.create_string_buffer(iv, 12), ctypes.create_string_buffer(head.encode(), len(head))
        g = Gcm(ctypes.cast(ivb, P), 12, 96, ctypes.cast(aad, P), len(head), 128); par = Item(0, ctypes.cast(byref(g), P), ctypes.sizeof(g))
        out, n = ctypes.create_string_buffer(len(data) + 16), ctypes.c_uint()
        ok(nss.PK11_Encrypt(key, ctypes.c_ulong(0x1087), byref(par), out, byref(n), len(data) + 16, data, len(data)))
        r = out.raw[:n.value]; return ".".join([head, "", b64(iv), b64(r[:-16]), b64(r[-16:])])
    d = sqlite3.connect(os.path.join(prof, "logins.db"))
    same = "id INTEGER PRIMARY KEY, origin TEXT, httpRealm TEXT, formActionOrigin TEXT, timeLastUsed INTEGER, timePasswordChanged INTEGER, secFields TEXT, guid TEXT"
    d.execute(f"CREATE TABLE loginsL ({same}, is_deleted TINYINT DEFAULT 0)"); d.execute(f"CREATE TABLE loginsM ({same}, is_overridden TINYINT DEFAULT 0)")
    for i, (o, n, p) in enumerate(logins):
        if i == 0: o = "moz-pwmngr-fixed-1://github.com"; n, p = logins[3][1:]; t = T + 3000
        elif i == 3: o, n, p = logins[0]; t = T
        else: t = T + i * 1000
        d.execute(f"INSERT INTO {'loginsL' if i % 2 else 'loginsM'} (origin, timeLastUsed, timePasswordChanged, secFields) VALUES (?,?,?,?)", (o, t, t, jwe(json.dumps({"u": n, "p": p}))))
    d.execute("INSERT INTO loginsL (origin, timePasswordChanged, secFields, is_deleted) VALUES ('https://usuniete.example', 0, ?, 1)", (jwe('{"u":"a","p":"b"}'),))
    d.execute("INSERT INTO loginsM (origin, timePasswordChanged, secFields, is_overridden) VALUES ('https://github.com', 0, ?, 1)", (jwe('{"u":"ola","p":"stare"}'),))
    d.execute("INSERT INTO loginsL (origin, timePasswordChanged, secFields) VALUES ('https://zepsute.example', 0, 'a..b.c.d')")
    d.commit(); d.close()
    with open(os.path.join(prof, "prefs.js"), "w") as f: f.write('user_pref("signon.storage.rust.active", true);\n')
    rows = rows[:1]    # what was left behind when the browser moved on
# a primary password is set by somebody who has been using the browser for a while: the keys are locked anew
if a.word: ok(nss.PK11_ChangePW(slot, b"", a.word.encode()))
with open(os.path.join(prof, "logins.json"), "w") as f: json.dump({"nextId": 9, "logins": rows, "version": 3}, f)

with open(os.path.join(prof, "autofill-profiles.json"), "w") as f: json.dump({"version": 1, "addresses": [
    {"guid": "1", "name": "Ola Maria Kos", "street-address": "Długa 1\nm. 2", "address-level2": "Łódź", "postal-code": "90-001", "country": "PL", "tel": "+48600000000", "email": "ola@example.com"},
    {"guid": "2", "given-name": "Jan", "family-name": "Kos", "address-level2": "Łódź"}, {"guid": "3", "deleted": True, "timeLastModified": 1}], "creditCards": [{"cc-number": "************1111", "cc-number-encrypted": "x"}]}, f)

d = sqlite3.connect(os.path.join(prof, "formhistory.sqlite"))
d.execute("CREATE TABLE moz_formhistory (id INTEGER PRIMARY KEY, fieldname TEXT NOT NULL, value TEXT NOT NULL, timesUsed INTEGER, firstUsed INTEGER, lastUsed INTEGER, guid TEXT)")
d.executemany("INSERT INTO moz_formhistory (fieldname, value, timesUsed, lastUsed) VALUES (?,?,?,?)", [("searchbar-history", "kot", 9, 1), ("email", "druga@example.org", 2, 5), ("login", "ola@example.com", 3, 9), ("q", "Ola@example.com", 1, 2), ("q", "napisz do ola@example.com dzisiaj", 1, 2)])
d.commit(); d.close()

name = os.path.join(prof, "places.sqlite"); d = sqlite3.connect(name, isolation_level=None)
d.execute("PRAGMA journal_mode=WAL"); d.execute("PRAGMA wal_autocheckpoint=0")
d.execute("CREATE TABLE moz_places (id INTEGER PRIMARY KEY, url TEXT, title TEXT, visit_count INTEGER DEFAULT 0, hidden INTEGER DEFAULT 0, last_visit_date INTEGER, guid TEXT)")
d.execute("CREATE TABLE moz_bookmarks (id INTEGER PRIMARY KEY, type INTEGER, fk INTEGER, parent INTEGER, position INTEGER, title TEXT, guid TEXT)")
d.executemany("INSERT INTO moz_places VALUES (?,?,?,?,?,?,?)", [(1, "https://pl.wikipedia.org/wiki/Szron", "Szron – Wikipedia", 3, 0, 1_700_000_400_000_000, "a"), (2, "https://kot.example/", "Kot", 6, 0, 1_700_000_300_000_000, "b"), (3, "https://support.mozilla.org/products/firefox", "Get Help", 0, 0, None, "c"), (4, "https://ramka.example/", "", 1, 1, 1_700_000_300_000_000, "d"), (5, "place:sort=8", "", 0, 0, None, "e"), (6, "about:config", "", 2, 0, 1_700_000_300_000_000, "f")])
d.executemany("INSERT INTO moz_bookmarks VALUES (?,?,?,?,?,?,?)", [(1, 2, None, 0, 0, "", "root________"), (2, 2, None, 1, 0, "menu", "menu________"), (3, 2, None, 1, 1, "toolbar", "toolbar_____"), (4, 2, None, 1, 2, "tags", "tags________"), (5, 2, None, 1, 3, "unfiled", "unfiled_____"), (6, 2, None, 2, 0, "Mozilla Firefox", "mff_________"), (7, 2, None, 4, 0, "zima", "tag1________"),
    (8, 1, 3, 6, 0, "Get Help", "x1"), (9, 1, 2, 5, 0, None, "x2"), (10, 1, 1, 3, 0, "Szron", "x3"), (11, 1, 1, 7, 0, None, "x4"), (12, 1, 5, 3, 1, "Most Visited", "x5")])
d.execute("PRAGMA wal_checkpoint(TRUNCATE)")
d.execute("UPDATE moz_places SET visit_count = 7, last_visit_date = 1700000500000000 WHERE id = 2")
# the browser is still running: the journal is never folded in
for n in ["", "-wal"]: shutil.copy(name + n, name + n + ".still")
d.close()
for n in ["", "-wal"]: os.replace(name + n + ".still", name + n)
assert os.path.getsize(name + "-wal") > 0

def lz4(b):
    "Only literals: a block that is allowed to be bigger than what is in it."
    n, r = len(b), bytearray([0xF0]); n -= 15
    while n >= 255: r.append(255); n -= 255
    r.append(n); return b"mozLz40\0" + struct.pack("<I", len(b)) + bytes(r) + b
tab = lambda u, t, **k: dict(entries=[{"url": "https://wczesniej.example/", "title": "x"}, {"url": u, "title": t}], index=2, **k)
with open(os.path.join(prof, "zen-sessions.jsonlz4"), "wb") as f: f.write(lz4(json.dumps({"spaces": [], "tabs": [tab("https://zwykla.example/", "Zwykła", pinned=False), tab("https://mail.example/inbox/7", "(3) Poczta", pinned=True, zenEssential=False, _zenPinnedInitialState={"entry": {"url": "https://mail.example/", "title": "Poczta"}}), tab("https://music.example/", "Muzyka", pinned=True, zenEssential=True)]}).encode()))
sys.stdout.flush(); os._exit(0)
