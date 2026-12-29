"""Uses Frost as a person would, with the real mouse and keyboard, and takes pictures. Runs on Windows only.

drive.py <frost.exe> <folder for pictures> [scene...]
"""
import ctypes, functools, http.server, os, subprocess, sys, threading, time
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
        super().do_GET()
srv = http.server.ThreadingHTTPServer(("127.0.0.1", 8765), functools.partial(Quiet, directory=site))
threading.Thread(target=srv.serve_forever, daemon=True).start()
HOME = "http://127.0.0.1:8765/index.html"
user = ctypes.windll.user32
user.FindWindowW.restype = wintypes.HWND

class Frost:
    def __init__(self, name, *args):
        self.data = os.path.join(os.environ["TEMP"], "frost-" + name)
        self.env = dict(os.environ, FROST_DATA=self.data, FROST_TRACE="1")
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
    def close(self):
        user.PostMessageW(wintypes.HWND(self.hwnd), 0x10, 1, 0)
        try: code = self.proc.wait(12)
        except subprocess.TimeoutExpired: self.proc.kill(); code = "hung"
        c = os.path.join(self.data, "crash.txt")
        print("closed with", code, open(c, encoding="utf8").read() if os.path.exists(c) else "", flush=True)

def type_(s): p.write(s, interval=.03)

def start():
    f = Frost("start").size(1280, 820); time.sleep(1.5); f.shot("start")
    f.click(f.w // 2, -46); f.shot("start-bar")
    p.press("esc"); time.sleep(.6)
    p.hotkey("ctrl", "l"); time.sleep(.7); type_("frost"); time.sleep(1.5); f.shot("start-search")
    f.close()

def page():
    f = Frost("page", HOME).size(1280, 820); time.sleep(5); f.shot("page")
    time.sleep(3); p.moveTo(*f.at(600, 500)); p.moveTo(*f.at(610, 500))
    def down(n=-1, times=4):
        for _ in range(times): p.scroll(120 * n); time.sleep(.08)
    down(); time.sleep(.6); f.shot("page-scrolled")
    f.film("hide", lambda: p.hotkey("alt", "b")); time.sleep(.8); f.shot("page-no-bar")
    f.film("show", lambda: p.hotkey("alt", "b")); time.sleep(.8); f.shot("page-back")
    down(1, 20); time.sleep(1)
    p.hotkey("ctrl", "l"); time.sleep(.8); f.shot("page-search"); type_("127.0.0.1:8765/two.html"); time.sleep(.4); f.shot("page-typed"); p.press("enter"); time.sleep(2); f.shot("page-two")
    p.hotkey("alt", "left"); time.sleep(1.5); f.shot("page-back-again")
    p.hotkey("ctrl", "t"); time.sleep(.7); type_("127.0.0.1:8765/two.html"); p.press("enter"); time.sleep(2.5); f.shot("page-tab-two")
    p.hotkey("ctrl", "shift", "a"); time.sleep(1.4); f.shot("page-cards")
    p.press("esc"); time.sleep(1); f.shot("page-after-cards")
    p.hotkey("ctrl", "tab"); time.sleep(1); f.shot("page-first-again")
    p.click(*f.at(700, 420), button="right"); time.sleep(1); f.shot("page-menu"); p.press("esc"); time.sleep(.5)
    p.hotkey("ctrl", "f"); time.sleep(.8); type_("Akapit"); time.sleep(1); f.shot("page-find"); p.press("esc"); time.sleep(.5)
    p.hotkey("ctrl", ","); time.sleep(1.2); f.shot("page-settings"); p.press("esc"); time.sleep(.8)
    f.close()

def more():
    f = Frost("more", HOME).size(1280, 820); time.sleep(8)
    f.click(150, 397, wait=1); f.shot("more-clicked")               # a button of the page
    f.click(280, 397, wait=.4); p.press("a"); p.hotkey("altright", "a"); time.sleep(.5); f.shot("more-typed")
    f.click(390, 350, wait=1.2); f.shot("more-download")
    f.click(287, 350, wait=2.5); f.shot("more-new-tab")
    p.hotkey("ctrl", "tab"); time.sleep(1)
    f.click(428, 397, wait=1.2); f.shot("more-permit"); p.press("esc"); time.sleep(.8)
    f.click(-96, -34, wait=1); f.shot("more-menu")                    # the three dots
    f.press(-120, -232); f.shot("more-menu-picked")                     # Shortcuts, clicked no faster than a person does
    p.press("esc"); time.sleep(.6)
    # the bar drawn sideways to the other tab, slowly
    x, y = f.at(260, -34); p.moveTo(x, y); p.mouseDown(); 
    for i in range(12): p.moveTo(x + 25 * i, y); time.sleep(.03)
    f.shot("more-turning"); 
    for i in range(12, 26): p.moveTo(x + 25 * i, y); time.sleep(.03)
    p.mouseUp(); time.sleep(1); f.shot("more-turned")
    f.film("cards", lambda: p.hotkey("ctrl", "shift", "a")); time.sleep(.6)
    f.film("other", lambda: f.click(300, 380, wait=0)); time.sleep(.8)
    p.hotkey("ctrl", "w"); time.sleep(.8); f.film("last", lambda: p.hotkey("ctrl", "w")); time.sleep(1); f.shot("more-empty")
    p.hotkey("ctrl", "shift", "a"); time.sleep(.8); f.shot("more-still-empty")
    f.close()

def tabs():
    f = Frost("tabs", HOME).size(1280, 820); time.sleep(8)
    for i in range(4):
        p.hotkey("ctrl", "t"); time.sleep(.7); type_(f"127.0.0.1:8765/{'two' if i % 2 == 0 else 'index'}.html?{i}"); p.press("enter"); time.sleep(2.2)
    f.shot("tabs-five")
    f.film("tab", lambda: f.click(470, -34, wait=0)); time.sleep(1); f.shot("tabs-first")
    p.moveTo(*f.at(720, -34), duration=.2); time.sleep(1.2); f.shot("tabs-hover")
    p.moveTo(*f.at(30, -34), duration=.2); time.sleep(1.2); f.shot("tabs-tip")
    x, y = f.at(470, -34); p.moveTo(x, y); p.mouseDown()
    for i in range(24): p.moveTo(x + 12 * i, y); time.sleep(.03)
    f.shot("tabs-carry"); p.mouseUp(); time.sleep(.8); f.shot("tabs-carried")
    f.film("tab-close", lambda: p.click(*f.at(560, -34), button="middle")); time.sleep(1); f.shot("tabs-four")
    p.click(*f.at(560, -34), button="right"); time.sleep(.8); f.shot("tabs-menu"); f.press(600, -92); f.shot("tabs-back-again"); p.hotkey("ctrl", "w"); time.sleep(.8)
    p.hotkey("alt", "k"); time.sleep(2); f.shot("tabs-twice")
    p.press("f1"); time.sleep(1); f.shot("tabs-keys"); p.press("esc"); time.sleep(.6)
    p.hotkey("ctrl", "shift", "w"); time.sleep(3)
    print("ctrl+shift+w:", f.proc.poll(), flush=True); assert f.proc.poll() == 0

def dark():
    subprocess.run(["reg", "add", r"HKCU\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize", "/v", "AppsUseLightTheme", "/t", "REG_DWORD", "/d", "0", "/f"], stdout=subprocess.DEVNULL)
    f = Frost("page", HOME).size(1280, 820); time.sleep(6); f.shot("dark-page"); p.hotkey("ctrl", "shift", "a"); time.sleep(1.2); f.shot("dark-cards"); f.close()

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

failed = 0
for s in [start, page, more, tabs, big, web, ads, install, dark]:
    if only and s.__name__ not in only: continue
    try: s()
    except Exception as e:
        failed += 1; print("FAILED", s.__name__, repr(e), flush=True)
        ImageGrab.grab().save(os.path.join(out, f"failed-{s.__name__}.png")); subprocess.run(["taskkill", "/f", "/im", os.path.basename(exe)])
    time.sleep(1)
sys.exit(failed)
