"""Uses Frost as a person would, with the real mouse and keyboard, and takes pictures. Runs on Windows only.

drive.py <frost.exe> <folder for pictures> [scene...]
"""
import re, json, ctypes, functools, http.server, os, subprocess, sys, threading, time
from ctypes import wintypes
ctypes.windll.shcore.SetProcessDpiAwareness(2)
import pyautogui as p
from PIL import ImageGrab

sys.stdout.reconfigure(encoding="utf-8"); p.FAILSAFE = False; p.PAUSE = 0.02
exe, out, only = os.path.abspath(sys.argv[1]), os.path.abspath(sys.argv[2]), sys.argv[3:]
os.makedirs(out, exist_ok=True)
site = os.path.join(os.path.dirname(os.path.abspath(__file__)), "site")
with open(os.path.join(site, "file.bin"), "wb") as z: z.write(bytes(3_000_000))
class Quiet(http.server.SimpleHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        if "ads.html" in self.path: print("asked for", self.path, time.strftime("%X"), flush=True)
        if "slow" in self.path: time.sleep(5)
        super().do_GET()
srv = http.server.ThreadingHTTPServer(("127.0.0.1", 8765), functools.partial(Quiet, directory=site))
threading.Thread(target=srv.serve_forever, daemon=True).start()
HOME = "http://127.0.0.1:8765/index.html"
user = ctypes.windll.user32
user.FindWindowW.restype = wintypes.HWND

class Frost:
    def __init__(self, name, *args, clear="", **env):
        self.data = os.path.join(os.environ["TEMP"], "frost-" + name)
        self.env = dict(os.environ, FROST_DATA=self.data, FROST_TRACE="1", FROST_CLEAR=clear, **env)
        self.args = args
        self.proc = subprocess.Popen([exe, *args], env=self.env, stderr=open(os.path.join(out, name + ".txt"), "a"))
        self.hwnd = None
        for _ in range(100):
            time.sleep(.2)
            self.hwnd = user.FindWindowW("FrostWindow", None)
            if self.hwnd and user.IsWindowVisible(wintypes.HWND(self.hwnd)): break
        assert self.hwnd, f"no window, exit code {self.proc.poll()}"
        self.rect()
    def rect(self):
        r = wintypes.RECT(); user.GetClientRect(wintypes.HWND(self.hwnd), ctypes.byref(r)); a = wintypes.POINT(0, 0); user.ClientToScreen(wintypes.HWND(self.hwnd), ctypes.byref(a))
        self.x, self.y, self.w, self.h = a.x, a.y, r.right, r.bottom
        return self
    def size(self, w, h, x=60, y=30):
        user.SetWindowPos(wintypes.HWND(self.hwnd), None, x, y, w, h, 4); time.sleep(.6); return self.rect()
    def at(self, x, y):
        "Negative numbers count from the right and the bottom."
        return self.x + (x if x >= 0 else self.w + x), self.y + (y if y >= 0 else self.h + y)
    def click(self, x, y, wait=.8, **k): p.moveTo(*self.at(x, y), duration=.1); time.sleep(.1); p.click(**k); time.sleep(wait)
    def press(self, x, y, wait=1): p.moveTo(*self.at(x, y), duration=.1); p.mouseDown(); time.sleep(.15); p.mouseUp(); time.sleep(wait)
    def shot(self, name, whole=False):
        self.rect(); b = None if whole else (self.x - 10, self.y - 10, self.x + self.w + 10, self.y + self.h + 10)
        ImageGrab.grab(b).save(os.path.join(out, name + ".png")); print("shot", name, flush=True)
    def film(self, name, act, n=14, gap=.03):
        t = threading.Thread(target=act); self.rect(); b = (self.x, self.y, self.x + self.w, self.y + self.h); t.start()
        for i in range(n): ImageGrab.grab(b).resize((self.w // 2, self.h // 2)).save(os.path.join(out, f"film-{name}-{i:02}.png")); time.sleep(gap)
        t.join()
    def proc_time(self):
        t = [wintypes.FILETIME() for _ in range(4)]; ctypes.windll.kernel32.GetProcessTimes(wintypes.HANDLE(int(self.proc._handle)), *map(ctypes.byref, t))
        return sum((x.dwHighDateTime << 32 | x.dwLowDateTime) for x in t[2:]) / 1e7
    def close(self):
        user.PostMessageW(wintypes.HWND(self.hwnd), 0x10, 1, 0)
        try: code = self.proc.wait(12)
        except subprocess.TimeoutExpired: self.proc.kill(); code = "hung"
        c = os.path.join(self.data, "crash.txt")
        print("closed with", code, open(c, encoding="utf8").read() if os.path.exists(c) else "", flush=True)

TABS = lambda i: (138, 122 + 44 * i)   # where a tab lies on the panel; there are no favourites here

def type_(s): p.write(s, interval=.03)

def start():
    f = Frost("start").size(1280, 820); time.sleep(1.5); f.shot("start")
    f.click(640, 25); f.shot("start-bar")
    p.press("esc"); time.sleep(.6)
    p.hotkey("ctrl", "l"); time.sleep(.7); type_("frost"); time.sleep(1.5); f.shot("start-search")
    f.close()
    # a little smaller than usual, thin lines once had bright dots at their bends
    data = os.path.join(os.environ["TEMP"], "frost-small"); os.makedirs(data, exist_ok=True)
    with open(os.path.join(data, "prefs.json"), "w") as z: z.write('{"size":95,"theme":"Dark"}')
    with open(os.path.join(data, "favorites.json"), "w") as z: json.dump([{"url": f"https://{h}/", "title": h} for h in ["github.com", "youtube.com", "google.com", "onet.pl"]], z)
    f = Frost("small", clear="1").size(1280, 820); time.sleep(3); f.shot("start-small")
    for u in ["https://github.com/", "https://www.youtube.com/", "https://www.google.com/"]: p.hotkey("ctrl", "t"); time.sleep(.7); type_(u); p.press("enter"); time.sleep(6)
    for _ in range(3): p.hotkey("ctrl", "w"); time.sleep(.6)
    time.sleep(1.5); f.shot("start-icons"); f.close()

def page():
    f = Frost("page", HOME).size(1280, 820); time.sleep(5); f.shot("page")
    time.sleep(3); p.moveTo(*f.at(600, 500)); p.moveTo(*f.at(610, 500))
    def down(n=-1, times=4):
        for _ in range(times): p.scroll(120 * n); time.sleep(.08)
    down(); time.sleep(.6); f.shot("page-scrolled")
    f.film("side", lambda: p.hotkey("alt", "b")); time.sleep(.8); f.shot("page-top")
    for s in ["right", "bottom", "left"]: p.hotkey("alt", "b"); time.sleep(1.2); f.shot("page-" + s)
    down(1, 20); time.sleep(1)
    p.hotkey("ctrl", "l"); time.sleep(.8); f.shot("page-search"); type_("127.0.0.1:8765/two.html"); time.sleep(.4); f.shot("page-typed"); p.press("enter"); time.sleep(2); f.shot("page-two")
    p.hotkey("alt", "left"); time.sleep(1.5); f.shot("page-back-again")
    p.hotkey("ctrl", "t"); time.sleep(.7); type_("127.0.0.1:8765/two.html"); p.press("enter"); time.sleep(2.5); f.shot("page-tab-two")
    p.hotkey("ctrl", "tab"); time.sleep(1); f.shot("page-first-again")
    p.click(*f.at(700, 420), button="right"); time.sleep(1); f.shot("page-menu"); p.press("esc"); time.sleep(.5)
    p.hotkey("ctrl", "f"); time.sleep(.8); type_("Akapit"); time.sleep(1); f.shot("page-find"); p.press("esc"); time.sleep(.5)
    p.hotkey("ctrl", ","); time.sleep(1.2); f.shot("page-settings"); p.press("esc"); time.sleep(.8)
    f.close()

def more():
    f = Frost("more", HOME).size(1280, 820); time.sleep(8)
    f.click(404, 413, wait=1); f.shot("more-clicked")               # a button of the page
    f.click(534, 413, wait=.4); p.press("a"); p.hotkey("altright", "a"); time.sleep(.5); f.shot("more-typed")
    f.click(644, 366, wait=1.2); f.shot("more-download")
    f.click(541, 366, wait=2.5); f.shot("more-new-tab")
    p.hotkey("ctrl", "tab"); time.sleep(1)
    f.click(682, 413, wait=1.2); f.shot("more-permit"); p.press("esc"); time.sleep(.8)
    f.click(-162, 25, wait=1); f.shot("more-menu")                    # the three dots
    f.press(-240, 49 + 7 + 36 * 10 + 11 * 3 + 18); f.shot("more-menu-picked")     # Settings, clicked no faster than a person does
    for i, n in enumerate(["bar", "icons", "tabs", "look", "start"]): f.click(*entry(i)); f.shot("more-set-" + n)
    p.press("esc"); time.sleep(.6)
    # the window is taken by the panel's head, and the panel by its edge
    x, y = f.at(120, 77); p.moveTo(x, y); p.mouseDown(); p.moveTo(x + 40, y + 20, duration=.3); p.mouseUp(); was = f.x; time.sleep(.5); f.rect(); print("moved by", f.x - was, flush=True); assert abs(f.x - was - 40) < 4
    x, y = f.at(269, 400); p.moveTo(x, y); p.mouseDown(); p.moveTo(x + 50, y, duration=.3); p.mouseUp(); time.sleep(.8); f.shot("more-wider"); p.moveTo(*f.at(319, 400)); p.doubleClick(); time.sleep(.8)
    f.film("other", lambda: p.hotkey("ctrl", "tab")); time.sleep(.8)
    p.hotkey("ctrl", "w"); time.sleep(.8); f.film("last", lambda: p.hotkey("ctrl", "w")); time.sleep(1); f.shot("more-empty")
    f.close()

def tabs():
    f = Frost("tabs", HOME).size(1280, 820); time.sleep(8)
    for i in range(4):
        p.hotkey("ctrl", "t"); time.sleep(.7); type_(f"127.0.0.1:8765/{'two' if i % 2 == 0 else 'index'}.html?{i}"); p.press("enter"); time.sleep(2.2)
    f.shot("tabs-five")
    f.film("tab", lambda: f.click(*TABS(0), wait=0)); time.sleep(1); f.shot("tabs-first")
    p.moveTo(*f.at(*TABS(2)), duration=.2); time.sleep(1.2); f.shot("tabs-hover")
    p.moveTo(*f.at(79, 25), duration=.2); time.sleep(1.2); f.shot("tabs-tip")
    f.click(41, 25, wait=1); f.shot("tabs-slim"); p.hotkey("alt", "s"); time.sleep(1)
    x, y = f.at(*TABS(0)); p.moveTo(x, y); p.mouseDown()
    for i in range(24): p.moveTo(x, y + 5 * i); time.sleep(.03)
    f.shot("tabs-carry"); p.mouseUp(); time.sleep(.8); f.shot("tabs-carried")
    f.film("tab-close", lambda: p.click(*f.at(*TABS(1)), button="middle")); time.sleep(1); f.shot("tabs-four")
    p.click(*f.at(*TABS(1)), button="right"); time.sleep(.8); f.shot("tabs-menu"); p.press("esc"); time.sleep(.5)
    p.hotkey("alt", "k"); time.sleep(2); f.shot("tabs-twice")
    p.press("f1"); time.sleep(1); f.shot("tabs-keys"); p.press("esc"); time.sleep(.6)
    p.hotkey("ctrl", "shift", "w"); time.sleep(3)
    print("ctrl+shift+w:", f.proc.poll(), flush=True); assert f.proc.poll() == 0

def pins():
    "Pages with a place of their own, the narrow panel, the light while a page loads and the corners of the page."
    data = os.path.join(os.environ["TEMP"], "frost-pins"); os.makedirs(data, exist_ok=True)
    with open(os.path.join(data, "prefs.json"), "w") as z: z.write('{"style":"Cards","slim":true}')
    kept = lambda: json.load(open(os.path.join(data, "pins.json"), encoding="utf8"))
    f = Frost("pins", HOME).size(1280, 820); time.sleep(8); f.shot("pins-none")
    corner = lambda n: ImageGrab.grab((f.x + 60, f.y + 40, f.x + 140, f.y + 90)).resize((1280, 800), 0).save(os.path.join(out, n + ".png"))
    corner("pins-corner")
    p.hotkey("ctrl", "t"); time.sleep(.7); type_("127.0.0.1:8765/two.html"); p.press("enter"); time.sleep(2.5)
    tab = lambda i: (41, 122 + 44 * i)
    p.moveTo(*f.at(*tab(0)), duration=.2); time.sleep(.6); f.shot("pins-cross")
    p.click(button="right"); time.sleep(.8); f.shot("pins-menu"); f.press(41 + 60, 122 + 6 + 34 * 4 + 18 + 17); f.shot("pins-one")
    time.sleep(1.5); assert [x["url"] for x in kept()] == [HOME], kept()
    f.click(41, 120); time.sleep(.6); f.shot("pins-open")
    p.hotkey("ctrl", "w"); time.sleep(1); f.shot("pins-asleep"); f.click(41, 120); time.sleep(3); f.shot("pins-awake")
    p.hotkey("ctrl", "l"); time.sleep(.5); type_("127.0.0.1:8765/two.html?slow"); f.film("search-go", lambda: p.press("enter"), 10)
    for i in range(3): time.sleep(.3); f.shot(f"pins-glow{i}")
    time.sleep(5); p.hotkey("alt", "1"); time.sleep(.5)
    # a link to another site leaves it alone and opens in the row
    p.hotkey("ctrl", "l"); time.sleep(.5); type_("127.0.0.1:8765/index.html"); p.press("enter"); time.sleep(2.5); f.click(300, 700)
    for _ in range(4): p.press("tab"); time.sleep(.1)
    p.press("enter"); time.sleep(3); f.shot("pins-other-site"); p.hotkey("alt", "1"); time.sleep(1); f.shot("pins-stays"); f.close()
    s = open(os.path.join(data, "session.json"), encoding="utf8").read(); print(s, flush=True); assert "localhost:8765/two.html" in s
    f = Frost("pins").size(1280, 820); time.sleep(5); f.shot("pins-again"); assert len(kept()) == 1; f.close()
    f = Frost("pins", clear="1").size(1280, 820); time.sleep(5); corner("pins-corner-clear"); f.close()

def google():
    "Google as it is today; its side strip should be gone."
    f = Frost("google", "https://www.google.com/search?q=exploration+indie+game&hl=pl").size(1280, 820); time.sleep(9); f.shot("google"); f.close()

def clear():
    "Pages without a ground of their own. There is no graphics chip here, so what is behind the window stays black."
    f = Frost("clear", HOME, clear="1").size(1280, 820); time.sleep(7); f.shot("clear-page")
    for i, u in enumerate(["127.0.0.1:8765/two.html", "https://pl.wikipedia.org/wiki/Szron", "https://github.com/rust-lang/rust", "https://www.youtube.com/"]):
        p.hotkey("ctrl", "l"); time.sleep(.6); type_(u); p.press("enter"); time.sleep(3 if i == 0 else 8); f.shot(f"clear-{i}")
    f.close()

def dark():
    subprocess.run(["reg", "add", r"HKCU\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize", "/v", "AppsUseLightTheme", "/t", "REG_DWORD", "/d", "0", "/f"], stdout=subprocess.DEVNULL)
    f = Frost("page", HOME).size(1280, 820); time.sleep(6); f.shot("dark-page"); p.hotkey("ctrl", "l"); time.sleep(.8); f.shot("dark-search"); f.close()

def big():
    f = Frost("page", HOME); p.hotkey("win", "up"); time.sleep(4); f.rect(); f.shot("big", True)
    p.press("f11"); time.sleep(1.5); f.shot("big-full", True); p.press("f11"); time.sleep(1.5); f.shot("big-back", True)
    f.close()

def web():
    f = Frost("web", "https://pl.wikipedia.org/wiki/Szron").size(1280, 820); time.sleep(9); f.shot("web-wiki")
    p.hotkey("ctrl", "l"); time.sleep(.6); type_("youtube.com/watch?v=aqz-KE-bpKQ"); p.press("enter"); time.sleep(9); f.shot("web-youtube")
    p.hotkey("ctrl", "l"); time.sleep(.6); type_("nie-ma-takiej-strony.example"); p.press("enter"); time.sleep(4); f.shot("web-missing")
    f.close()

def ads():
    f = Frost("ads").size(1280, 820); time.sleep(25)                   # the lists come in the background
    p.hotkey("ctrl", "l"); time.sleep(.6); type_("http://frost.example:8765/ads.html"); p.press("enter")
    said = lambda: open(os.path.join(out, "ads.txt"), encoding="utf8").read()
    for _ in range(80):                                                # the runner is sometimes slow to find the first host
        if "ramka" in said(): break
        time.sleep(.5)
    time.sleep(1); f.shot("ads")
    f.close()
    print("ads:", [x.strip() for x in open(os.path.join(out, "ads.txt"), encoding="utf8") if "Title" in x][-1:], flush=True)
    assert "ukryta" in said()

def entry(i): "Where the name of a page of the settings lies, in a window 820 high."; return 436, 175 + 36 * i + 9 * sum(i >= g for g in (3, 5, 8, 11))

def zen():
    "Moves in from a made-up Zen, signs in with what came over, and keeps a new password."
    here = os.path.join(os.path.dirname(os.path.abspath(__file__)), "appdata")
    f = Frost("zen", "http://127.0.0.1:8765/login.html", APPDATA=here).size(1280, 820); time.sleep(6)
    log = lambda: open(os.path.join(out, "zen.txt"), encoding="utf8").read()
    def until(what, secs=15):
        for _ in range(secs * 5):
            if re.search(what, log()): return re.findall(what, log())
            time.sleep(.2)
        f.shot("zen-stuck"); raise AssertionError("never saw " + what)
    p.hotkey("alt", "u"); time.sleep(1); f.shot("zen-none"); p.press("esc"); time.sleep(.6)
    p.hotkey("ctrl", ","); time.sleep(1); f.click(*entry(10)); until(r"Sources\("); time.sleep(.5); f.shot("zen-found")
    f.press(637, 507); until(r"Brought None new 4 changed 0 same 0 failed 1 contacts 4 favourites 4 visits 2"); time.sleep(.8); f.shot("zen-moved")
    p.press("esc"); time.sleep(.6); p.hotkey("alt", "u"); time.sleep(1); f.shot("zen-list"); p.press("esc"); time.sleep(.8)
    kept = open(os.path.join(f.data, "Passwords"), "rb").read(); assert b"tajne-1" not in kept and b"github" not in kept, "not sealed"
    assert not [x for x in os.listdir(f.data) if x.startswith("moving")]
    f.click(600, 50 + 105); at = until(r"Offers \{ id: \d+, at: \[([\d., ]+)\]")[-1]; x, y, w, h = map(float, at.split(",")); print("field at", x, y, w, h, flush=True); time.sleep(.6); f.shot("zen-offer")
    f.press(int(x + 60), int(y + h + 6 + 6 + 25)); f.shot("zen-filled"); p.press("enter")
    until("Zalogowano ola / Zażółć gęślą jaźń 🐝"); time.sleep(2); assert "AskSave" not in log(), "asked about what it knows"
    p.hotkey("alt", "left"); time.sleep(2.5)
    f.click(600, 50 + 105); p.hotkey("ctrl", "a"); type_("nowy"); p.press("esc"); time.sleep(.4)
    f.click(600, 50 + 355); p.hotkey("ctrl", "a"); type_("inne-haslo-7"); p.press("enter")
    until(r'AskSave .*name: "nowy", again: false'); time.sleep(.8); f.shot("zen-ask"); f.press(869, 730); f.shot("zen-kept")
    until(r'Keys .*sub: "nowy"')
    f.close(); assert "inne-haslo-7" not in "".join(l for l in log().splitlines() if "Title" not in l and "Url" not in l), "a password in the trace"
    f = Frost("zen", APPDATA=here).size(1280, 820); time.sleep(3); p.hotkey("alt", "u"); time.sleep(1); f.shot("zen-again"); f.close()

def install():
    home = os.path.join(os.environ["LOCALAPPDATA"], "Programs", "Frost", "Frost.exe")
    links = [os.path.join(os.environ["APPDATA"], r"Microsoft\Windows\Start Menu\Programs\Frost.lnk")]
    print("install", subprocess.run([exe, "--install", "--quiet"], timeout=60).returncode, os.path.exists(home), [os.path.exists(x) for x in links], flush=True)
    assert os.path.exists(home) and all(map(os.path.exists, links))
    listed = lambda: subprocess.run(["reg", "query", r"HKCU\Software\Microsoft\Windows\CurrentVersion\Uninstall\Frost", "/v", "UninstallString"], capture_output=True, text=True)
    print(listed().stdout.strip(), flush=True)
    print("uninstall", subprocess.run([home, "--uninstall", "--quiet"], timeout=60).returncode, flush=True); time.sleep(6)
    print("left", os.path.exists(home), [os.path.exists(x) for x in links], listed().returncode == 0, flush=True)
    assert not os.path.exists(home) and not any(map(os.path.exists, links)) and listed().returncode

def rest():
    "A page nobody touches must not keep the computer busy."
    f = Frost("rest", HOME).size(1280, 820); p.moveTo(*f.at(600, 500)); time.sleep(8)
    log = os.path.join(out, "rest.txt"); was = f.proc_time(); time.sleep(10); spent = f.proc_time() - was
    p.moveTo(*f.at(140, 300)); time.sleep(3); p.moveTo(*f.at(600, 500)); time.sleep(3); f.close()
    told = [(int(m[1]), float(m[2])) for m in re.finditer(r"pictures (\d+) in ([\d.]+) s", open(log).read())]
    print(f"at rest: {spent:.2f} s of the processor in 10 s, pictures {told}", flush=True)
    assert spent < .5 and any(t > 8 for _, t in told)

failed = 0
for s in [start, page, rest, more, tabs, pins, clear, big, web, google, ads, zen, install, dark]:
    if only and s.__name__ not in only: continue
    try: s()
    except Exception as e:
        failed += 1; print("FAILED", s.__name__, repr(e), flush=True)
        ImageGrab.grab().save(os.path.join(out, f"failed-{s.__name__}.png")); subprocess.run(["taskkill", "/f", "/im", os.path.basename(exe)])
    time.sleep(1)
sys.exit(failed)
