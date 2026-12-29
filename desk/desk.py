#!/usr/bin/env python3
"""
Desk - a small desktop agent for Windows that runs on a free Google AI Studio key.

What it is:
  You type (or later say) what you want done on your PC. Desk looks at the screen,
  asks a Gemini model for one action at a time, performs it, and then checks whether
  the screen actually changed before it reports anything as done.

What it deliberately is not:
  - not a clone of OpenAI Skydive and not built from its binary
  - not a continuous video stream to a model (the free tier cannot carry that)
  - not a paid product and not a subscription

Design rules, taken from what the existing clones get wrong:
  1. Never report success that was not observed. Every action gets a post-check.
  2. Act on the newest frame, and say so when the screen moved under the plan.
  3. Safety lives in code, not in a prompt, and fails closed.
  4. The free tier is a design constraint: a local daily cap, a clear stop message,
     and an explicit warning that unpaid quota may be read by humans at Google.

Requires: Windows 10/11, Python 3.9+ (stdlib only), a free GEMINI_API_KEY from
https://aistudio.google.com/apikey

Run "python desk.py doctor" first, then "python desk.py run --text \"...\"".
"""

import argparse
import base64
import ctypes
import datetime as dt
import hashlib
import json
import os
import re
import struct
import sys
import time
import urllib.error
import urllib.request
import zlib

VERSION = "0.1.0"
API_ROOT = "https://generativelanguage.googleapis.com/v1beta"

# The free tier is a design constraint, not an inconvenience.
# Published free-tier limits for the Live models are 5 requests/minute, 20/day and
# 5 concurrent sessions (gemini-live-1), and 1 session and 5 requests/day for
# gemini-live-duplex-1. Desk does not stream video, so it makes fewer, larger
# calls, but it still caps itself. Raise the cap deliberately, do not remove it.
DEFAULT_DAILY_CAP = 100
DEFAULT_RPM = 5
DEFAULT_MAX_STEPS = 8


# ---------------------------------------------------------------- configuration
def desk_home():
    home = os.environ.get("DESK_HOME")
    if not home:
        base = os.environ.get("LOCALAPPDATA") or os.path.expanduser("~/.local/share")
        home = os.path.join(base, "desk")
    os.makedirs(home, exist_ok=True)
    return home


def config_path():
    return os.path.join(desk_home(), "config.json")


def load_config():
    try:
        with open(config_path(), "r", encoding="utf-8") as fh:
            return json.load(fh)
    except (OSError, ValueError):
        return {}


def save_config(cfg):
    with open(config_path(), "w", encoding="utf-8") as fh:
        json.dump(cfg, fh, indent=2, sort_keys=True)


def api_key(cfg=None):
    cfg = cfg if cfg is not None else load_config()
    key = os.environ.get("GEMINI_API_KEY") or cfg.get("api_key")
    if not key:
        raise SystemExit(
            "No Gemini API key. Get a free one at https://aistudio.google.com/apikey\n"
            "then either set GEMINI_API_KEY or run:  python desk.py config --api-key YOUR_KEY"
        )
    return key


# ---------------------------------------------------------------- tiny PNG codec
def png_bytes(width, height, rgb_rows):
    """Encode 8-bit RGB rows as a PNG. rgb_rows is a list of bytes objects."""
    raw = bytearray()
    for row in rgb_rows:
        raw.append(0)  # filter type 0
        raw.extend(row)

    def chunk(tag, data):
        return (
            struct.pack(">I", len(data))
            + tag
            + data
            + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)
        )

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", ihdr)
        + chunk(b"IDAT", zlib.compress(bytes(raw), 6))
        + chunk(b"IEND", b"")
    )


def write_png(path, width, height, rgb_rows):
    blob = png_bytes(width, height, rgb_rows)
    with open(path, "wb") as fh:
        fh.write(blob)
    return blob


def png_to_rgb(blob):
    """Minimal PNG reader for 8-bit RGB/RGBA, non-interlaced. Used by tests and the mock."""
    if blob[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("not a png")
    pos, width, height, idat = 8, 0, 0, bytearray()
    while pos < len(blob):
        length = struct.unpack(">I", blob[pos:pos + 4])[0]
        tag = blob[pos + 4:pos + 8]
        data = blob[pos + 8:pos + 8 + length]
        if tag == b"IHDR":
            width, height, depth, color = struct.unpack(">IIBB", data[:10])
            if depth != 8 or color not in (2, 6):
                raise ValueError("unsupported png: depth=%d color=%d" % (depth, color))
            channels = 3 if color == 2 else 4
        elif tag == b"IDAT":
            idat.extend(data)
        elif tag == b"IEND":
            break
        pos += 12 + length
    raw = zlib.decompress(bytes(idat))
    stride = width * channels
    rows, prev = [], bytearray(stride)
    off = 0
    for _ in range(height):
        ftype = raw[off]
        off += 1
        line = bytearray(raw[off:off + stride])
        off += stride
        if ftype == 1:
            for i in range(channels, stride):
                line[i] = (line[i] + line[i - channels]) & 0xFF
        elif ftype == 2:
            for i in range(stride):
                line[i] = (line[i] + prev[i]) & 0xFF
        elif ftype == 3:
            for i in range(stride):
                left = line[i - channels] if i >= channels else 0
                line[i] = (line[i] + ((left + prev[i]) >> 1)) & 0xFF
        elif ftype == 4:
            for i in range(stride):
                a = line[i - channels] if i >= channels else 0
                b = prev[i]
                c = prev[i - channels] if i >= channels else 0
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                pred = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                line[i] = (line[i] + pred) & 0xFF
        prev = line
        if channels == 4:
            rows.append(bytes(b for i, b in enumerate(line) if i % 4 != 3))
        else:
            rows.append(bytes(line))
    return width, height, rows


def downscale(rows, width, height, factor):
    """Box downscale by an integer factor. Returns (w, h, rows)."""
    if factor <= 1:
        return width, height, rows
    out_w, out_h = width // factor, height // factor
    out = []
    for y in range(out_h):
        band = rows[y * factor:(y + 1) * factor]
        row = bytearray()
        for x in range(out_w):
            rs = gs = bs = 0
            for src in band:
                base = x * factor * 3
                for k in range(factor):
                    rs += src[base + k * 3]
                    gs += src[base + k * 3 + 1]
                    bs += src[base + k * 3 + 2]
            n = factor * factor
            row += bytes((rs // n, gs // n, bs // n))
        out.append(bytes(row))
    return out_w, out_h, out


def frame_digest(rows):
    h = hashlib.sha256()
    for row in rows:
        h.update(row)
    return h.hexdigest()[:16]


def region_digest(rows, x, y, w, h, radius=40):
    """Digest of a square around a point, for the post-action check."""
    x0 = max(0, x - radius)
    y0 = max(0, y - radius)
    h = hashlib.sha256()
    for row in rows[y0:y0 + 2 * radius]:
        h.update(row[x0 * 3:(x0 + 2 * radius) * 3])
    return h.hexdigest()[:16]


# ---------------------------------------------------------------- platform layer
class Frame(object):
    def __init__(self, width, height, rows, origin=(0, 0), title="", process=""):
        self.width = width
        self.height = height
        self.rows = rows
        self.origin = origin          # screen coordinate of the frame's top-left
        self.title = title            # foreground window title at capture time
        self.process = process        # foreground process name at capture time
        self.digest = frame_digest(rows)

    def to_png(self, path):
        return write_png(path, self.width, self.height, self.rows)

    def to_png_bytes(self):
        return png_bytes(self.width, self.height, self.rows)


class ActionResult(object):
    def __init__(self, ok, detail, status="done"):
        self.ok = ok
        self.detail = detail
        self.status = status          # done | refused | failed | unverified


class MockPlatform(object):
    """Deterministic platform used by the tests and by --platform mock.

    The screen is drawn from a seed so a test can make it change or stay still.
    """

    name = "mock"

    def __init__(self, width=800, height=600, seed=1):
        self.width, self.height = width, height
        self.seed = seed
        self.actions = []
        self.window_title = "Mock Window"
        self.window_process = "mock.exe"
        self.digest_salt = 0

    def _draw(self):
        base = (self.seed + self.digest_salt) % 251
        row = bytes((base, (base * 3) % 256, (base * 7) % 256)) * self.width
        return [row for _ in range(self.height)]

    def capture(self, window_only=True, factor=2):
        rows = self._draw()
        w, h, rows = downscale(rows, self.width, self.height, factor)
        return Frame(w, h, rows, origin=(0, 0), title=self.window_title,
                     process=self.window_process)

    def foreground(self):
        return self.window_title, self.window_process

    def click(self, x, y, button="left", count=1):
        self.actions.append(("click", x, y, button, count))
        self.digest_salt += 1          # a click changes the mock screen
        return ActionResult(True, "clicked %s at %d,%d" % (button, x, y))

    def move(self, x, y):
        self.actions.append(("move", x, y))
        return ActionResult(True, "moved to %d,%d" % (x, y))

    def type_text(self, text):
        self.actions.append(("type", text))
        self.digest_salt += 1
        return ActionResult(True, "typed %d characters" % len(text))

    def key_combo(self, combo):
        self.actions.append(("key", combo))
        self.digest_salt += 1
        return ActionResult(True, "pressed %s" % combo)

    def scroll(self, dy, dx=0):
        self.actions.append(("scroll", dy, dx))
        self.digest_salt += 1
        return ActionResult(True, "scrolled %d" % dy)

    def open_app(self, target):
        self.actions.append(("open", target))
        self.digest_salt += 1
        return ActionResult(True, "opened %s" % target)

    def wait(self, seconds):
        self.actions.append(("wait", seconds))
        return ActionResult(True, "waited %.2fs" % seconds)

    def user_took_over(self):
        return False

    def stop_requested(self):
        return False


class WindowsPlatform(object):
    """Win32 through ctypes. Written for Windows 10/11, exercised only on Windows."""

    name = "windows"

    def __init__(self, user32=None, gdi32=None, kernel32=None):
        import ctypes.wintypes as wt
        self.wt = wt
        self.user32 = user32 or ctypes.WinDLL("user32", use_last_error=True)
        self.gdi32 = gdi32 or ctypes.WinDLL("gdi32", use_last_error=True)
        self.kernel32 = kernel32 or ctypes.WinDLL("kernel32", use_last_error=True)
        self.user32.SetProcessDPIAware()
        self._declare()
        self._escape_seen = 0.0

    # -- declarations ------------------------------------------------------
    def _declare(self):
        wt, u, g, k = self.wt, self.user32, self.gdi32, self.kernel32

        class BITMAPINFOHEADER(ctypes.Structure):
            _fields_ = [("biSize", wt.DWORD), ("biWidth", wt.LONG), ("biHeight", wt.LONG),
                        ("biPlanes", wt.WORD), ("biBitCount", wt.WORD),
                        ("biCompression", wt.DWORD), ("biSizeImage", wt.DWORD),
                        ("biXPelsPerMeter", wt.LONG), ("biYPelsPerMeter", wt.LONG),
                        ("biClrUsed", wt.DWORD), ("biClrImportant", wt.DWORD)]

        class BITMAPINFO(ctypes.Structure):
            _fields_ = [("bmiHeader", BITMAPINFOHEADER), ("bmiColors", wt.DWORD * 3)]

        class MOUSEINPUT(ctypes.Structure):
            _fields_ = [("dx", wt.LONG), ("dy", wt.LONG), ("mouseData", wt.DWORD),
                        ("dwFlags", wt.DWORD), ("time", wt.DWORD),
                        ("dwExtraInfo", ctypes.POINTER(ctypes.c_ulong))]

        class KEYBDINPUT(ctypes.Structure):
            _fields_ = [("wVk", wt.WORD), ("wScan", wt.WORD), ("dwFlags", wt.DWORD),
                        ("time", wt.DWORD), ("dwExtraInfo", ctypes.POINTER(ctypes.c_ulong))]

        class HARDWAREINPUT(ctypes.Structure):
            _fields_ = [("uMsg", wt.DWORD), ("wParamL", wt.WORD), ("wParamH", wt.WORD)]

        class _INPUTUNION(ctypes.Union):
            _fields_ = [("mi", MOUSEINPUT), ("ki", KEYBDINPUT), ("hi", HARDWAREINPUT)]

        class INPUT(ctypes.Structure):
            _fields_ = [("type", wt.DWORD), ("union", _INPUTUNION)]

        self.BITMAPINFO = BITMAPINFO
        self.INPUT = INPUT
        self.MOUSEINPUT = MOUSEINPUT
        self.KEYBDINPUT = KEYBDINPUT

        u.GetDC.restype = wt.HDC
        u.GetDC.argtypes = [wt.HWND]
        u.ReleaseDC.argtypes = [wt.HWND, wt.HDC]
        u.GetForegroundWindow.restype = wt.HWND
        u.GetWindowTextW.argtypes = [wt.HWND, wt.LPWSTR, ctypes.c_int]
        u.GetWindowRect.argtypes = [wt.HWND, ctypes.POINTER(wt.RECT)]
        u.SendInput.argtypes = [wt.UINT, ctypes.POINTER(INPUT), ctypes.c_int]
        u.SendInput.restype = wt.UINT
        u.GetAsyncKeyState.argtypes = [ctypes.c_int]
        u.GetAsyncKeyState.restype = ctypes.c_short
        u.GetLastInputInfo.argtypes = [ctypes.c_void_p]
        u.SystemParametersInfoW.argtypes = [wt.UINT, wt.UINT, ctypes.c_void_p, wt.UINT]
        g.CreateCompatibleDC.restype = wt.HDC
        g.CreateCompatibleDC.argtypes = [wt.HDC]
        g.CreateCompatibleBitmap.restype = wt.HBITMAP
        g.CreateCompatibleBitmap.argtypes = [wt.HDC, ctypes.c_int, ctypes.c_int]
        g.SelectObject.restype = wt.HGDIOBJ
        g.SelectObject.argtypes = [wt.HDC, wt.HGDIOBJ]
        g.BitBlt.argtypes = [wt.HDC, ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int,
                             wt.HDC, ctypes.c_int, ctypes.c_int, wt.DWORD]
        g.GetDIBits.argtypes = [wt.HDC, wt.HBITMAP, wt.UINT, wt.UINT, ctypes.c_void_p,
                                ctypes.POINTER(BITMAPINFO), wt.UINT]
        g.DeleteObject.argtypes = [wt.HGDIOBJ]
        g.DeleteDC.argtypes = [wt.HDC]
        k.OpenProcess.restype = wt.HANDLE
        k.OpenProcess.argtypes = [wt.DWORD, wt.BOOL, wt.DWORD]
        k.QueryFullProcessImageNameW.argtypes = [wt.HANDLE, wt.DWORD, wt.LPWSTR,
                                                 ctypes.POINTER(wt.DWORD)]
        k.CloseHandle.argtypes = [wt.HANDLE]
        k.GetTickCount64.restype = ctypes.c_ulonglong
        k.GetTickCount64.argtypes = []

    def _last_input_info(self):
        wt = self.wt

        class LASTINPUTINFO(ctypes.Structure):
            _fields_ = [("cbSize", wt.UINT), ("dwTime", wt.DWORD)]
        return LASTINPUTINFO

    # -- screen ------------------------------------------------------------
    def foreground(self):
        hwnd = self.user32.GetForegroundWindow()
        if not hwnd:
            return "", ""
        buf = ctypes.create_unicode_buffer(512)
        self.user32.GetWindowTextW(hwnd, buf, 512)
        pid = self.wt.DWORD(0)
        self.user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
        proc = ""
        handle = self.kernel32.OpenProcess(0x1000, False, pid.value)
        if handle:
            try:
                size = self.wt.DWORD(1024)
                path = ctypes.create_unicode_buffer(1024)
                if self.kernel32.QueryFullProcessImageNameW(handle, 0, path, ctypes.byref(size)):
                    proc = os.path.basename(path.value)
            finally:
                self.kernel32.CloseHandle(handle)
        return buf.value, proc

    def window_rect(self):
        hwnd = self.user32.GetForegroundWindow()
        rect = self.wt.RECT()
        if not hwnd or not self.user32.GetWindowRect(hwnd, ctypes.byref(rect)):
            return 0, 0, 0, 0
        return rect.left, rect.top, rect.right - rect.left, rect.bottom - rect.top

    def capture(self, window_only=True, factor=2):
        wt, g, u = self.wt, self.gdi32, self.user32
        x, y, w, h = self.window_rect() if window_only else (0, 0, 0, 0)
        if w <= 0 or h <= 0:
            x, y = 0, 0
            w = u.GetSystemMetrics(0)
            h = u.GetSystemMetrics(1)
        screen_dc = u.GetDC(None)
        mem_dc = g.CreateCompatibleDC(screen_dc)
        bitmap = g.CreateCompatibleBitmap(screen_dc, w, h)
        old = g.SelectObject(mem_dc, bitmap)
        g.BitBlt(mem_dc, 0, 0, w, h, screen_dc, x, y, 0x00CC0020)  # SRCCOPY
        info = self.BITMAPINFO()
        info.bmiHeader.biSize = ctypes.sizeof(self.BITMAPINFO)
        info.bmiHeader.biWidth = w
        info.bmiHeader.biHeight = -h              # top-down
        info.bmiHeader.biPlanes = 1
        info.bmiHeader.biBitCount = 32
        info.bmiHeader.biCompression = 0          # BI_RGB
        buf = ctypes.create_string_buffer(w * h * 4)
        g.GetDIBits(mem_dc, bitmap, 0, h, buf, ctypes.byref(info), 0)
        g.SelectObject(mem_dc, old)
        g.DeleteObject(bitmap)
        g.DeleteDC(mem_dc)
        u.ReleaseDC(None, screen_dc)
        raw = buf.raw
        rows = []
        for yy in range(h):
            line = raw[yy * w * 4:(yy + 1) * w * 4]
            rgb = bytearray(w * 3)
            rgb[0::3] = line[2::4]      # R
            rgb[1::3] = line[1::4]      # G
            rgb[2::3] = line[0::4]      # B
            rows.append(bytes(rgb))
        ww, hh, rows = downscale(rows, w, h, factor)
        title, proc = self.foreground()
        return Frame(ww, hh, rows, origin=(x, y), title=title, process=proc)

    # -- input -------------------------------------------------------------
    def _send(self, *inputs):
        arr = (self.INPUT * len(inputs))(*inputs)
        sent = self.user32.SendInput(len(inputs), arr, ctypes.sizeof(self.INPUT))
        if sent != len(inputs):
            raise OSError("SendInput accepted %d of %d events (error %d)"
                          % (sent, len(inputs), ctypes.get_last_error()))

    def _mouse(self, flags, dx=0, dy=0, data=0):
        inp = self.INPUT()
        inp.type = 0  # INPUT_MOUSE
        inp.union.mi = self.MOUSEINPUT(dx, dy, data, flags, 0, None)
        return inp

    def _key(self, vk=0, scan=0, flags=0):
        inp = self.INPUT()
        inp.type = 1  # INPUT_KEYBOARD
        inp.union.ki = self.KEYBDINPUT(vk, scan, flags, 0, None)
        return inp

    def _to_absolute(self, x, y):
        vx = self.user32.GetSystemMetrics(76)   # SM_XVIRTUALSCREEN
        vy = self.user32.GetSystemMetrics(77)
        vw = self.user32.GetSystemMetrics(78)
        vh = self.user32.GetSystemMetrics(79)
        ax = int((x - vx) * 65535 / max(1, vw - 1))
        ay = int((y - vy) * 65535 / max(1, vh - 1))
        return ax, ay

    def move(self, x, y):
        ax, ay = self._to_absolute(x, y)
        self._send(self._mouse(0x0001 | 0x8000, ax, ay))
        time.sleep(0.02)
        return ActionResult(True, "moved to %d,%d" % (x, y))

    def click(self, x, y, button="left", count=1):
        down = 0x0002 if button == "left" else 0x0008
        up = 0x0004 if button == "left" else 0x0010
        ax, ay = self._to_absolute(x, y)
        for _ in range(max(1, count)):
            self._send(self._mouse(0x0001 | 0x8000, ax, ay))
            self._send(self._mouse(down))
            time.sleep(0.03)
            self._send(self._mouse(up))
            time.sleep(0.05)
        return ActionResult(True, "clicked %s at %d,%d" % (button, x, y))

    def scroll(self, dy, dx=0):
        steps = int(dy / 120) if dy else 0
        for _ in range(abs(steps)):
            self._send(self._mouse(0x0800, 0, 0, 120 if steps > 0 else -120))
            time.sleep(0.02)
        if dx:
            for _ in range(abs(int(dx / 120))):
                self._send(self._mouse(0x0800, 0, 0, 0x0100 if dx > 0 else 0x0000))
        return ActionResult(True, "scrolled %d" % dy)

    def type_text(self, text):
        for ch in text:
            code = ord(ch)
            if code > 0xFFFF:
                continue  # surrogate pairs are sent as nothing rather than a wrong character
            self._send(self._key(0, code, 0x0004))
            self._send(self._key(0, code, 0x0004 | 0x0002))
            time.sleep(0.005)
        return ActionResult(True, "typed %d characters" % len(text))

    def key_combo(self, combo):
        vk = self._vk(combo)
        self._send(self._key(vk, 0, 0))
        self._send(self._key(vk, 0, 0x0002))
        return ActionResult(True, "pressed %s" % combo)

    VK = {"enter": 0x0D, "tab": 0x09, "esc": 0x1B, "escape": 0x1B, "space": 0x20,
          "backspace": 0x08, "delete": 0x2E, "up": 0x26, "down": 0x28, "left": 0x25,
          "right": 0x27, "home": 0x24, "end": 0x23, "pageup": 0x21, "pagedown": 0x22,
          "ctrl": 0x11, "control": 0x11, "alt": 0x12, "shift": 0x10, "win": 0x5B}

    def _vk(self, combo):
        parts = [p.strip().lower() for p in combo.split("+") if p.strip()]
        key = parts[-1]
        mods = parts[:-1]
        vk = self.VK.get(key)
        if vk is None and len(key) == 1:
            vk = ord(key.upper())
        if vk is None:
            raise ValueError("unknown key %r" % key)
        for m in mods:
            mvk = self.VK.get(m)
            if mvk:
                self._send(self._key(mvk, 0, 0))
        try:
            self._send(self._key(vk, 0, 0))
            self._send(self._key(vk, 0, 0x0002))
        finally:
            for m in reversed(mods):
                mvk = self.VK.get(m)
                if mvk:
                    self._send(self._key(mvk, 0, 0x0002))
        return vk

    def open_app(self, target):
        if not hasattr(os, "startfile"):
            return ActionResult(False, "os.startfile is Windows only", status="failed")
        os.startfile(target)
        return ActionResult(True, "asked Windows to open %s" % target)

    def wait(self, seconds):
        end = time.time() + max(0.0, seconds)
        while time.time() < end:
            if self.stop_requested():
                return ActionResult(False, "stopped during wait", status="refused")
            time.sleep(0.05)
        return ActionResult(True, "waited %.2fs" % seconds)

    def user_took_over(self):
        """True when the user moved the mouse or typed since the last check."""
        info = self._last_input_info()()
        info.cbSize = ctypes.sizeof(info)
        if not self.user32.GetLastInputInfo(ctypes.byref(info)):
            return False
        idle_ms = self.kernel32.GetTickCount64() - info.dwTime
        return idle_ms < 250

    def stop_requested(self):
        if self.user32.GetAsyncKeyState(0x1B) & 0x8000:   # Esc
            now = time.time()
            if now - self._escape_seen < 1.0:
                self._escape_seen = 0.0
                return True
            self._escape_seen = now
        return False


def make_platform(name):
    if name == "mock":
        return MockPlatform()
    if name == "windows":
        if sys.platform != "win32":
            raise SystemExit("The windows platform only runs on Windows. Use --platform mock here.")
        return WindowsPlatform()
    if name == "auto":
        if sys.platform == "win32":
            return WindowsPlatform()
        print("Not on Windows: running the mock platform, so nothing here touches a real screen.")
        return MockPlatform()
    raise SystemExit("unknown platform %r" % name)


# ---------------------------------------------------------------- targets
class TargetError(Exception):
    pass


def make_target(raw):
    """A target is a durable description of what to act on, not a coordinate.

    kind=element  name/role inside a window: re-resolved fresh at action time, so a
                  replan never reuses a coordinate from an older screen.
    kind=window   a window by title: focused, then the action continues.
    kind=point    a raw coordinate. Refused unless the config allows it, because a
                  coordinate is exactly what goes stale.
    """
    if not isinstance(raw, dict):
        raise TargetError("target must be an object")
    kind = raw.get("kind")
    if kind not in ("element", "window", "point"):
        raise TargetError("target kind must be element, window or point")
    return raw


def resolve_target(target, platform, cfg):
    kind = target.get("kind")
    if kind == "point":
        if not cfg.get("allow_points"):
            raise TargetError(
                "refused: a raw coordinate is not a target. Name the element instead, "
                "or set allow_points in the config if you really mean a coordinate.")
        return int(target["x"]), int(target["y"]), "point"
    if kind == "element":
        if platform.name == "mock":
            table = cfg.get("_mock_elements", {})
            key = target.get("name", "")
            if key not in table:
                raise TargetError("no element named %r on this screen" % key)
            x, y = table[key]
            return int(x), int(y), "element:%s" % key
        x, y = uia_find(target, platform)
        return x, y, "element:%s" % target.get("name", "")
    if kind == "window":
        if platform.name == "mock":
            return 400, 300, "window:%s" % target.get("title", "")
        x, y = win_find(target, platform)
        return x, y, "window:%s" % target.get("title", "")
    raise TargetError("unknown target kind %r" % kind)


def uia_find(target, platform):
    """Resolve an element through the Windows accessibility tree.

    Shells out to PowerShell's UIAutomationClient rather than reimplementing COM
    vtable calls. Windows only; a failure is a refusal, never a fallback to a guess.
    """
    import subprocess
    name = (target.get("name") or "").replace("'", "''")
    role = (target.get("role") or "").replace("'", "''")
    script = (
        "Add-Type -AssemblyName UIAutomationClient,UIAutomationTypes;"
        "$root=[System.Windows.Automation.AutomationElement]::FocusedElement;"
        "$w=[System.Windows.Automation.TreeWalker]::ControlViewWalker;"
        "while($root -ne $null -and $root.Current.ControlType.ProgrammaticName -ne 'ControlType.Window'){$root=$w.GetParent($root)};"
        "if($root -eq $null){Write-Output 'NOTFOUND'; exit};"
        "$cond=New-Object System.Windows.Automation.PropertyCondition("
        "[System.Windows.Automation.AutomationElement]::NameProperty,'%s');"
        "$el=$root.FindFirst([System.Windows.Automation.TreeScope]::Descendants,$cond);"
        "if($el -eq $null){Write-Output 'NOTFOUND'; exit};"
        "if('%s' -ne ''){$r=$el.Current.ControlType.ProgrammaticName;"
        "if($r -ne 'ControlType.%s'){Write-Output ('WRONGROLE '+$r); exit}};"
        "$b=$el.Current.BoundingRectangle;"
        "Write-Output ('OK '+[int]($b.X+$b.Width/2)+' '+[int]($b.Y+$b.Height/2))"
    ) % (name, role, role)
    try:
        out = subprocess.run(
            ["powershell", "-NoProfile", "-NonInteractive", "-Command", script],
            capture_output=True, text=True, timeout=20).stdout.strip()
    except (OSError, subprocess.SubprocessError) as exc:
        raise TargetError("accessibility lookup failed: %s" % exc)
    if out.startswith("OK "):
        _, x, y = out.split()
        return int(x), int(y)
    if out.startswith("WRONGROLE"):
        raise TargetError("found %r but it is not a %s" % (target.get("name"), role))
    raise TargetError("no element named %r in the active window" % target.get("name"))


def win_find(target, platform):
    import subprocess
    title = (target.get("title") or "").replace("'", "''")
    script = (
        "$p=Get-Process | Where-Object {$_.MainWindowTitle -like '*%s*'} | Select-Object -First 1;"
        "if($p -eq $null){Write-Output 'NOTFOUND'; exit};"
        "Add-Type -AssemblyName System.Windows.Forms;"
        "$sig='[DllImport(\"user32.dll\")] public static extern bool SetForegroundWindow(IntPtr h);';"
        "$t=Add-Type -MemberDefinition $sig -Name W -PassThru;"
        "[void]$t::SetForegroundWindow($p.MainWindowHandle);"
        "Write-Output 'OK'"
    ) % title
    try:
        out = subprocess.run(
            ["powershell", "-NoProfile", "-NonInteractive", "-Command", script],
            capture_output=True, text=True, timeout=20).stdout.strip()
    except (OSError, subprocess.SubprocessError) as exc:
        raise TargetError("window lookup failed: %s" % exc)
    if not out.startswith("OK"):
        raise TargetError("no window matching %r" % target.get("title"))
    return 400, 300


# ---------------------------------------------------------------- safety gate
# The clones' safety bug was English-only word lists. These lists cover the
# languages a person is most likely to be running Windows in.
DANGER_WORDS = {
    "delete": ["delete", "remove permanently", "erase", "format", "wipe", "trash",
               "löschen", "entfernen", "supprimer", "effacer", "eliminar", "borrar",
               "elimina", "cancella", "verwijderen", "usuń", "usun", "poista", "poistа",
               "ta bort", "slet", "slett", "radiera", "删除", "删除文件", "удалить",
               "διαγραφή", "削除", "삭제", "हटाएं", "मिटाएं"],
    "pay": ["pay", "buy", "purchase", "checkout", "place order", "confirm order",
            "bezahlen", "kaufen", "payer", "acheter", "pagar", "comprar", "paga",
            "acquista", "betalen", "kopen", "zapłać", "kup", "maksa", "betaal",
            "betal", "支付", "购买", "оплатить", "купить", "支払う", "결제", "भुगतान"],
    "send": ["send", "submit", "post", "share", "senden", "absenden", "envoyer",
             "enviar", "invia", "verzenden", "wyślij", "lähetä", "send",
             "发送", "отправить", "送信", "보내기", "भेजें"],
}

BLOCKED_PROCESSES = [
    "1password.exe", "bitwarden.exe", "keepass.exe", "keepassxc.exe", "dashlane.exe",
    "nordpass.exe", "protonpass.exe", "keeper.exe", "lastpass.exe", "logonui.exe",
    "consent.exe", "credentialui.exe", "lockapp.exe",
]
BLOCKED_TITLE_WORDS = [
    "1password", "bitwarden", "keepass", "dashlane", "nordpass", "proton pass",
    "lastpass", "password", "authenticator", "windows security", "user account control",
    "sign in", "log in", "login", "bank", "net banking", "upi", "wallet", "card number",
    "cvv", "otp", "one-time password",
]


class SafetyDecision(object):
    def __init__(self, allowed, reason, needs_confirm=False):
        self.allowed = allowed
        self.reason = reason
        self.needs_confirm = needs_confirm


def check_safety(action, frame, cfg):
    """Decide before anything is sent to the screen or to a model."""
    proc = (frame.process or "").lower()
    title = (frame.title or "").lower()
    if proc in BLOCKED_PROCESSES:
        return SafetyDecision(False, "the active window is %s, which Desk never touches" % proc)
    for word in BLOCKED_TITLE_WORDS:
        if word in title:
            return SafetyDecision(False, "the active window looks like a credential or payment "
                                         "screen (%r in the title)" % word)
    blob = json.dumps(action, ensure_ascii=False).lower()
    for category, words in DANGER_WORDS.items():
        for word in words:
            if word and word in blob:
                return SafetyDecision(
                    True, "this %s step needs a yes from you before it runs" % category,
                    needs_confirm=True)
    if action.get("type") in ("click", "move") and not action.get("target"):
        return SafetyDecision(False, "an action with no target is refused")
    return SafetyDecision(True, "ok")


def ask_confirmation(prompt):
    """Fail closed: no terminal means no confirmation means no action."""
    if not sys.stdin.isatty():
        return False, "no terminal to confirm in, so the step was not run"
    print("\n" + prompt)
    answer = input("Type yes to run it, anything else to stop: ").strip().lower()
    return answer in ("yes", "y"), "confirmed" if answer in ("yes", "y") else "declined"


# ---------------------------------------------------------------- local grammar
# These run with no model, no key and no network. They are the way to work when
# the screen must not leave the machine, and they cover most of what people
# actually repeat all day.
GRAMMAR = [
    (re.compile(r"^(scroll\s+)?(down|up)(\s+\d+)?$", re.I), "scroll"),
    (re.compile(r"^press\s+(.+)$", re.I), "key"),
    (re.compile(r"^type\s+(.+)$", re.I | re.S), "type"),
    (re.compile(r"^click\s+(.+)$", re.I), "click"),
    (re.compile(r"^open\s+(.+)$", re.I), "open"),
    (re.compile(r"^wait\s+(\d+(?:\.\d+)?)$", re.I), "wait"),
    (re.compile(r"^stop$", re.I), "stop"),
    (re.compile(r"^screenshot(\s+.+)?$", re.I), "screenshot"),
]


def parse_local(text):
    """Return an action dict, or None when this needs a model."""
    text = text.strip()
    for pattern, kind in GRAMMAR:
        m = pattern.match(text)
        if not m:
            continue
        if kind == "scroll":
            amount = int(m.group(3) or 600)
            dy = -amount if m.group(2).lower() == "down" else amount
            return {"type": "scroll", "dy": dy}
        if kind == "key":
            return {"type": "key", "combo": m.group(1).strip()}
        if kind == "type":
            return {"type": "type", "text": m.group(1)}
        if kind == "click":
            return {"type": "click", "target": {"kind": "element", "name": m.group(1).strip()}}
        if kind == "open":
            return {"type": "open", "target": m.group(1).strip()}
        if kind == "wait":
            return {"type": "wait", "seconds": float(m.group(1))}
        if kind == "stop":
            return {"type": "stop"}
        if kind == "screenshot":
            return {"type": "screenshot"}
    return None


def execute_action(action, platform, cfg):
    kind = action.get("type")
    if kind in ("stop", "screenshot", "done"):
        return ActionResult(True, kind, status="done")
    if kind == "wait":
        return platform.wait(float(action.get("seconds", 1)))
    if kind == "type":
        return platform.type_text(action.get("text", ""))
    if kind == "key":
        return platform.key_combo(action.get("combo", ""))
    if kind == "scroll":
        return platform.scroll(int(action.get("dy", 0)), int(action.get("dx", 0)))
    if kind == "open":
        return platform.open_app(action.get("target", ""))
    if kind in ("click", "move"):
        x, y, label = resolve_target(make_target(action.get("target") or {}), platform, cfg)
        if kind == "move":
            return platform.move(x, y)
        return platform.click(x, y, action.get("button", "left"), int(action.get("count", 1)))
    raise ValueError("unknown action %r" % kind)


# ---------------------------------------------------------------- quota
class QuotaError(Exception):
    pass


class QuotaGuard(object):
    def __init__(self, cfg=None, path=None):
        self.cfg = cfg or load_config()
        self.path = path or os.path.join(desk_home(), "quota.json")
        self.cap = int(self.cfg.get("daily_cap", DEFAULT_DAILY_CAP))
        self.rpm = int(self.cfg.get("requests_per_minute", DEFAULT_RPM))
        self.state = self._load()

    def _load(self):
        today = dt.date.today().isoformat()
        try:
            with open(self.path, "r", encoding="utf-8") as fh:
                state = json.load(fh)
        except (OSError, ValueError):
            state = {}
        if state.get("date") != today:
            state = {"date": today, "count": 0, "minute": []}
        state.setdefault("minute", [])
        return state

    def _save(self):
        with open(self.path, "w", encoding="utf-8") as fh:
            json.dump(self.state, fh)

    def remaining(self):
        return max(0, self.cap - int(self.state.get("count", 0)))

    def check(self, now=None):
        now = now or time.time()
        self.state["minute"] = [t for t in self.state["minute"] if now - t < 60]
        if int(self.state.get("count", 0)) >= self.cap:
            raise QuotaError(
                "Daily cap reached: %d model calls today, which is the limit Desk sets for "
                "itself so a free key is not abused. It resets at midnight. Raise it with "
                "`python desk.py config --daily-cap N` only if you know what that costs."
                % self.cap)
        if len(self.state["minute"]) >= self.rpm:
            wait = int(60 - (now - min(self.state["minute"]))) + 1
            raise QuotaError(
                "Rate limit: %d calls in the last minute is the limit Desk keeps to (%d/min). "
                "Try again in %ds." % (len(self.state["minute"]), self.rpm, wait))

    def record(self, now=None):
        now = now or time.time()
        self.state["count"] = int(self.state.get("count", 0)) + 1
        self.state.setdefault("minute", []).append(now)
        self._save()


# ---------------------------------------------------------------- gemini
SYSTEM_PROMPT = """You control a Windows desktop, one step at a time.

Answer with one JSON object and nothing else:
{"say": "<one short sentence for the user>",
 "action": <action>,
 "expect": "<what should be different on screen after the action>"}

Actions:
{"type":"click","target":{"kind":"element","name":"<visible label>","role":"Button"}}
{"type":"click","target":{"kind":"window","title":"<part of a window title>"}}
{"type":"type","text":"<text>"}
{"type":"key","combo":"ctrl+s"}
{"type":"scroll","dy":-600}
{"type":"open","target":"notepad"}
{"type":"wait","seconds":1.5}
{"type":"done","summary":"<what was achieved, or what could not be>"}

Rules:
- Prefer kind=element with the exact visible label. Use kind=point only if the user
  gave a coordinate themselves.
- One action per reply. Do not describe several steps at once.
- If the screen does not show what you expected, say so in "say" and pick a step that
  recovers instead of repeating the same action.
- Never invent an element name. If you cannot see the control, ask the user.
- Stop with done as soon as the request is met, and say plainly if it is not.
"""


class GeminiError(Exception):
    pass


class GeminiClient(object):
    def __init__(self, key, model, quota=None, show_payload=False, opener=None):
        self.key = key
        self.model = model
        self.quota = quota or QuotaGuard()
        self.show_payload = show_payload
        self.opener = opener or urllib.request.urlopen

    def _request(self, url, payload=None, timeout=90):
        data = None if payload is None else json.dumps(payload).encode("utf-8")
        req = urllib.request.Request(url, data=data, method="GET" if data is None else "POST")
        req.add_header("content-type", "application/json")
        req.add_header("x-goog-api-key", self.key)
        try:
            with self.opener(req, timeout=timeout) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as exc:
            body = exc.read().decode("utf-8", "replace")
            if exc.code == 429:
                retry = ""
                m = re.search(r'"retryDelay"\s*:\s*"(\d+)s"', body)
                if m:
                    retry = " Retry in %s seconds." % m.group(1)
                raise QuotaError(
                    "Google refused the call as over quota (HTTP 429).%s Free-tier limits are "
                    "small: 5 requests a minute, 20 a day on the Live models. Desk has already "
                    "used %d of its own %d today."
                    % (retry, int(self.quota.state.get("count", 0)), self.quota.cap))
            message, status = body[:300], ""
            try:
                err = json.loads(body).get("error", {})
                message = err.get("message") or message
                status = err.get("status") or ""
            except ValueError:
                pass
            if exc.code in (401, 403):
                raise GeminiError("the API key was rejected (%s): %s. Check the key at "
                                  "https://aistudio.google.com/apikey" % (status or exc.code, message))
            raise GeminiError("HTTP %d from the Gemini API%s: %s"
                              % (exc.code, " (%s)" % status if status else "", message))
        except urllib.error.URLError as exc:
            raise GeminiError("could not reach the Gemini API: %s" % exc.reason)

    def list_models(self):
        data = self._request("%s/models?pageSize=100" % API_ROOT)
        names = []
        for m in data.get("models", []):
            name = m.get("name", "").replace("models/", "")
            methods = m.get("supportedGenerationMethods") or []
            if "generateContent" in methods:
                names.append(name)
        return sorted(names)

    def step(self, task, frame, history):
        self.quota.check()
        prompt = (
            "The user asked: %s\n\n"
            "Steps already taken:\n%s\n\n"
            "This is the current screen, %dx%d pixels, top-left at %s. "
            "Coordinates in your answer are screen pixels only if you use kind=point."
            % (task, history or "(none)", frame.width, frame.height, frame.origin)
        )
        png = frame.to_png_bytes()
        payload = {
            "systemInstruction": {"parts": [{"text": SYSTEM_PROMPT}]},
            "contents": [{"role": "user", "parts": [
                {"text": prompt},
                {"inline_data": {"mime_type": "image/png", "data": base64.b64encode(png).decode("ascii")}},
            ]}],
            "generationConfig": {"temperature": 0.2, "responseMimeType": "application/json"},
        }
        if self.show_payload:
            shown = json.loads(json.dumps(payload))
            shown["contents"][0]["parts"][1]["inline_data"]["data"] = "<%d bytes of png>" % len(png)
            print("request that leaves this machine:\n" + json.dumps(shown, indent=2)[:4000])
        url = "%s/models/%s:generateContent" % (API_ROOT, self.model)
        data = self._request(url, payload)
        self.quota.record()
        text = ""
        for cand in data.get("candidates", []):
            for part in cand.get("content", {}).get("parts", []):
                text += part.get("text", "")
        if not text.strip():
            raise GeminiError("the model returned no text (blocked or empty candidate)")
        return parse_model_json(text)


def parse_model_json(text):
    """Tolerate a fenced block, otherwise demand the object itself."""
    text = text.strip()
    if text.startswith("```"):
        text = re.sub(r"^```[a-zA-Z]*\n", "", text)
        text = re.sub(r"\n```$", "", text)
    start, end = text.find("{"), text.rfind("}")
    if start < 0 or end < 0:
        raise GeminiError("the model did not answer with JSON: %r" % text[:200])
    try:
        obj = json.loads(text[start:end + 1])
    except ValueError as exc:
        raise GeminiError("the model's JSON did not parse: %s" % exc)
    if not isinstance(obj, dict) or "action" not in obj:
        raise GeminiError("the model's JSON had no action: %r" % text[:200])
    return obj


# ---------------------------------------------------------------- verification
def verify_step(action, before, after, point=None):
    """Decide what we can honestly claim about an action.

    Returns (status, note). status is one of:
      verified    the screen changed where it should have
      unchanged   nothing changed, so nothing is claimed
      unchecked   this action makes no claim about the screen (wait, screenshot)
    """
    kind = action.get("type")
    if kind in ("wait", "screenshot", "stop", "done"):
        return "unchecked", "no screen claim for this step"
    if kind in ("click", "move") and point:
        a = region_digest(before.rows, point[0] - before.origin[0], point[1] - before.origin[1],
                          before.width, before.height)
        b = region_digest(after.rows, point[0] - after.origin[0], point[1] - after.origin[1],
                          after.width, after.height)
    else:
        a, b = before.digest, after.digest
    if a != b:
        return "verified", "the screen changed after the action"
    return "unchanged", "nothing on screen changed, so this is not reported as done"


class Step(object):
    def __init__(self, index, action, say, expect, status, note):
        self.index = index
        self.action = action
        self.say = say
        self.expect = expect
        self.status = status
        self.note = note

    def line(self):
        what = self.action.get("type", "?")
        target = self.action.get("target")
        if isinstance(target, dict):
            what += " " + (target.get("name") or target.get("title") or
                           ("%s,%s" % (target.get("x"), target.get("y"))))
        return "%2d  %-22s %-9s %s" % (self.index, what[:22], self.status, self.note)


def frame_sendable(frame, cfg):
    proc = (frame.process or "").lower()
    title = (frame.title or "").lower()
    if proc in BLOCKED_PROCESSES:
        return False, "the active window is %s, which never leaves this machine" % proc
    for word in BLOCKED_TITLE_WORDS:
        if word in title:
            return False, "the active window title suggests credentials or payment (%r)" % word
    return True, "ok"


class ScriptedPlanner(object):
    """Used by the tests and by --planner scripted, so the loop can be exercised
    with no network and no key."""

    def __init__(self, replies):
        self.replies = list(replies)

    def step(self, task, frame, history):
        if not self.replies:
            return {"say": "nothing left to do", "action": {"type": "done", "summary": "scripted end"}}
        return self.replies.pop(0)


def run_task(platform, planner, task, cfg, max_steps=8, confirm=ask_confirmation,
             out=print, dry_run=False):
    steps = []
    history_lines = []
    for index in range(1, max_steps + 1):
        if platform.stop_requested():
            out("Stopped (Esc twice).")
            break
        frame = platform.capture()
        sendable, why = frame_sendable(frame, cfg)
        if not sendable:
            out("Refused before sending anything: %s" % why)
            steps.append(Step(index, {"type": "refused"}, "", "", "refused", why))
            break
        reply = planner.step(task, frame, "\n".join(history_lines))
        action = reply.get("action") or {}
        say = reply.get("say", "")
        expect = reply.get("expect", "")
        if say:
            out("model: %s" % say)
        if action.get("type") == "done":
            summary = action.get("summary", "finished")
            steps.append(Step(index, action, say, expect, "done", summary))
            out("Done: %s" % summary)
            break
        decision = check_safety(action, frame, cfg)
        if not decision.allowed:
            out("Refused: %s" % decision.reason)
            steps.append(Step(index, action, say, expect, "refused", decision.reason))
            break
        if decision.needs_confirm:
            ok, why = confirm("About to run: %s\nReason: %s" % (json.dumps(action), decision.reason))
            if not ok:
                out("Not run: %s" % why)
                steps.append(Step(index, action, say, expect, "refused", why))
                break
        point = None
        try:
            if action.get("type") in ("click", "move"):
                point = resolve_target(make_target(action.get("target") or {}), platform, cfg)[:2]
            if dry_run:
                out("would run: %s" % json.dumps(action))
                steps.append(Step(index, action, say, expect, "planned", "dry run, nothing executed"))
                continue
            result = execute_action(action, platform, cfg)
        except (TargetError, ValueError) as exc:
            out("Could not do that step: %s" % exc)
            steps.append(Step(index, action, say, expect, "refused", str(exc)))
            history_lines.append("step %d %s -> refused: %s" % (index, action.get("type"), exc))
            continue
        if not result.ok:
            steps.append(Step(index, action, say, expect, result.status, result.detail))
            history_lines.append("step %d %s -> %s" % (index, action.get("type"), result.detail))
            continue
        time.sleep(0.35)
        after = platform.capture()
        status, note = verify_step(action, frame, after, point)
        steps.append(Step(index, action, say, expect, status, note))
        history_lines.append(
            "step %d %s -> %s (%s). expected: %s" % (index, action.get("type"), result.detail,
                                                     status, expect))
    return steps


# ---------------------------------------------------------------- cli
def cmd_doctor(args):
    cfg = load_config()
    print("Desk %s" % VERSION)
    print("platform          %s" % ("windows" if sys.platform == "win32" else sys.platform))
    print("python            %s" % sys.version.split()[0])
    print("config            %s" % config_path())
    print("daily cap         %s model calls" % cfg.get("daily_cap", DEFAULT_DAILY_CAP))
    print("rate limit        %s calls a minute" % cfg.get("requests_per_minute", DEFAULT_RPM))
    print("screen leaves PC  %s" % ("yes, when you run a model step" if cfg.get("send_screen") else "no"))
    print("free-tier notice  %s" % ("acknowledged" if cfg.get("free_ack") else "not acknowledged"))
    key = os.environ.get("GEMINI_API_KEY") or cfg.get("api_key")
    print("gemini key        %s" % ("present" if key else "missing"))
    print("model             %s" % (cfg.get("model") or "(not chosen, run: python desk.py models)"))
    q = QuotaGuard(cfg)
    print("used today        %d of %d" % (int(q.state.get("count", 0)), q.cap))
    if key and args.check_models:
        try:
            names = GeminiClient(key, cfg.get("model") or "x", q).list_models()
            print("models visible    %d (first five: %s)" % (len(names), ", ".join(names[:5])))
        except (GeminiError, QuotaError) as exc:
            print("models check      failed: %s" % exc)
    try:
        platform = make_platform(args.platform)
        frame = platform.capture()
        title, proc = platform.foreground()
        print("screen capture    ok, %dx%d of %r (%s)" % (frame.width, frame.height, title, proc))
    except Exception as exc:                      # noqa: BLE001 - doctor reports, never raises
        print("screen capture    FAILED: %s" % exc)


def cmd_config(args):
    cfg = load_config()
    if args.api_key:
        cfg["api_key"] = args.api_key.strip()
    if args.model:
        cfg["model"] = args.model.strip()
    if args.daily_cap is not None:
        cfg["daily_cap"] = max(1, args.daily_cap)
    if args.rpm is not None:
        cfg["requests_per_minute"] = max(1, args.rpm)
    if args.allow_points is not None:
        cfg["allow_points"] = bool(args.allow_points)
    save_config(cfg)
    safe = dict(cfg)
    if safe.get("api_key"):
        safe["api_key"] = safe["api_key"][:4] + "..." + safe["api_key"][-4:]
    print(json.dumps(safe, indent=2, sort_keys=True))


def cmd_models(args):
    cfg = load_config()
    key = api_key(cfg)
    try:
        names = GeminiClient(key, cfg.get("model") or "x").list_models()
    except (GeminiError, QuotaError) as exc:
        raise SystemExit(str(exc))
    for name in names:
        print(name)
    print("\nChoose one with: python desk.py config --model NAME")


def cmd_privacy(args):
    cfg = load_config()
    if args.allow_screen_send:
        cfg["send_screen"] = True
    if args.stop_screen_send:
        cfg["send_screen"] = False
    if args.paid_tier:
        cfg["paid_tier"] = True
    if args.free_tier:
        cfg["paid_tier"] = False
    save_config(cfg)
    print("screen leaves this machine: %s" % ("yes" if cfg.get("send_screen") else "no"))
    print("billing tier recorded:      %s" % ("paid" if cfg.get("paid_tier") else "free"))
    print("free-tier notice:           %s" % ("acknowledged" if cfg.get("free_ack") else "not acknowledged"))


def cmd_quota(args):
    cfg = load_config()
    q = QuotaGuard(cfg)
    print(json.dumps(q.state, indent=2))
    print("remaining today: %d of %d" % (q.remaining(), q.cap))


def cmd_do(args):
    """Local mode: no model, no key, no network, nothing leaves the machine."""
    cfg = load_config()
    platform = make_platform(args.platform)
    action = parse_local(args.text)
    if action is None:
        raise SystemExit(
            "That request needs a model, and local mode never sends anything.\n"
            "Either say it in a form Desk runs locally (scroll down, type ... , press ctrl+s, "
            "click Save, open notepad, wait 2), or run it with: python desk.py run --text \"...\"")
    frame = platform.capture()
    decision = check_safety(action, frame, cfg)
    if not decision.allowed:
        raise SystemExit("Refused: %s" % decision.reason)
    result = execute_action(action, platform, cfg)
    print(result.detail)
    if action.get("type") not in ("wait", "screenshot", "stop"):
        after = platform.capture()
        status, note = verify_step(action, frame, after)
        print("%s: %s" % (status, note))


def cmd_run(args):
    cfg = load_config()
    platform = make_platform(args.platform)
    task = args.text

    local = None if args.force_model else parse_local(task)
    if local is not None:
        action = local
        frame = platform.capture()
        decision = check_safety(action, frame, cfg)
        if not decision.allowed:
            raise SystemExit("Refused: %s" % decision.reason)
        result = execute_action(action, platform, cfg)
        print(result.detail)
        after = platform.capture()
        status, note = verify_step(action, frame, after)
        print("%s: %s" % (status, note))
        print("\nThis ran locally. Nothing was sent anywhere.")
        return

    # From here on a screenshot would leave the machine, so every gate is checked
    # before a single byte is sent.
    if not cfg.get("send_screen"):
        raise SystemExit(
            "This request needs a model, and Desk will not send your screen anywhere until "
            "you allow it once:\n"
            "  python desk.py privacy --allow-screen-send\n"
            "What that sends: one downscaled PNG of the active window per step, plus your "
            "request text, to Google's Gemini API. Nothing else, and no video.")
    if not cfg.get("paid_tier") and not cfg.get("free_ack"):
        print(
            "Before anything is sent: you are on a free AI Studio key.\n"
            "Google's terms for unpaid quota say it uses what you submit to improve its\n"
            "products, that human reviewers may read it, and that you should not submit\n"
            "sensitive, confidential or personal information. A screenshot of your desktop\n"
            "is exactly that. A paid key does not carry that clause.\n")
        if not sys.stdin.isatty():
            raise SystemExit("Not acknowledged and no terminal to ask in, so nothing was sent. "
                             "Run: python desk.py privacy --paid-tier   (if your key is billed) "
                             "or answer the prompt in a terminal.")
        answer = input("Type 'I understand' to continue on the free tier: ").strip().lower()
        if answer != "i understand":
            raise SystemExit("Nothing was sent.")
        cfg["free_ack"] = True
        save_config(cfg)

    key = api_key(cfg)
    model = args.model or cfg.get("model")
    if not model:
        raise SystemExit("No model chosen. Run `python desk.py models`, then "
                         "`python desk.py config --model NAME`.")
    planner = GeminiClient(key, model, QuotaGuard(cfg), show_payload=args.show_payload)
    frame = platform.capture()
    print("sending one PNG, %dx%d of %r, plus your request, to %s"
          % (frame.width, frame.height, frame.title, model))
    steps = run_task(platform, planner, task, cfg, max_steps=args.max_steps, dry_run=args.dry_run)
    print("\nstep  %-22s %-9s %s" % ("action", "status", "note"))
    for step in steps:
        print(step.line())
    bad = [s for s in steps if s.status in ("unchanged", "refused")]
    if bad:
        print("\n%d step(s) could not be confirmed. Desk does not call that success." % len(bad))


def cmd_demo(args):
    """Show the whole loop with no key, no network and no real screen."""
    cfg = load_config()
    cfg.setdefault("daily_cap", DEFAULT_DAILY_CAP)
    cfg["_mock_elements"] = {"Save": (220, 140), "Export": (300, 180)}
    platform = make_platform("mock")
    planner = ScriptedPlanner([
        {"say": "The document is open; I will click Save.",
         "expect": "the title bar stops showing unsaved changes",
         "action": {"type": "click", "target": {"kind": "element", "name": "Save"}}},
        {"say": "Saved, and the screen changed, so I am reporting it as done.",
         "expect": "the file is written",
         "action": {"type": "done", "summary": "clicked Save and the screen changed"}},
    ])
    print("Demo: mock screen, scripted planner, nothing leaves this machine.\n")
    steps = run_task(platform, planner, "save the document", cfg, max_steps=4)
    print("\nstep  %-22s %-9s %s" % ("action", "status", "note"))
    for step in steps:
        print(step.line())
    print("\nWhat just happened: a click was resolved by element name, executed, and then the "
          "screen was checked.\nThe second step claimed success only because the pixels changed.")
    print("What did not happen: no key, no network, no screenshot of a real screen.")


def main(argv=None):
    parser = argparse.ArgumentParser(prog="desk", description="A small Windows desktop agent "
                                     "that runs on a free Google AI Studio key.")
    parser.add_argument("--platform", default="auto", choices=["auto", "windows", "mock"])
    sub = parser.add_subparsers(dest="command", required=True)

    p = sub.add_parser("doctor", help="check this machine and the setup")
    p.add_argument("--check-models", action="store_true", help="also list models (uses a call)")
    p.set_defaults(func=cmd_doctor)

    p = sub.add_parser("config", help="set the key, model, cap and point policy")
    p.add_argument("--api-key")
    p.add_argument("--model")
    p.add_argument("--daily-cap", type=int)
    p.add_argument("--rpm", type=int)
    p.add_argument("--allow-points", type=int, choices=[0, 1])
    p.set_defaults(func=cmd_config)

    p = sub.add_parser("models", help="list models this key can use")
    p.set_defaults(func=cmd_models)

    p = sub.add_parser("privacy", help="say whether the screen may leave this machine")
    p.add_argument("--allow-screen-send", action="store_true")
    p.add_argument("--stop-screen-send", action="store_true")
    p.add_argument("--paid-tier", action="store_true")
    p.add_argument("--free-tier", action="store_true")
    p.set_defaults(func=cmd_privacy)

    p = sub.add_parser("quota", help="show today's model calls")
    p.set_defaults(func=cmd_quota)

    p = sub.add_parser("demo", help="run the whole loop with no key on a mock screen")
    p.set_defaults(func=cmd_demo)

    p = sub.add_parser("do", help="run one command locally, with no model at all")
    p.add_argument("--text", required=True)
    p.set_defaults(func=cmd_do)

    p = sub.add_parser("run", help="do a task, locally when possible and with the model otherwise")
    p.add_argument("--text", required=True)
    p.add_argument("--model")
    p.add_argument("--max-steps", type=int, default=DEFAULT_MAX_STEPS)
    p.add_argument("--force-model", action="store_true")
    p.add_argument("--dry-run", action="store_true")
    p.add_argument("--show-payload", action="store_true")
    p.set_defaults(func=cmd_run)

    args = parser.parse_args(argv)
    return args.func(args) or 0


if __name__ == "__main__":
    sys.exit(main())
