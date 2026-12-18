import asyncio
import base64
import hashlib
import io
import os
import secrets
import stat
import sys
from pathlib import Path

from PIL import Image, ImageOps
from usb.core import USBTimeoutError

PHOTO_DIR = Path(__file__).resolve().parent / "recieve_photos"
EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp", ".bmp", ".gif", ".tif", ".tiff"}


class UsbSender:
    def __init__(self, endpoint):
        self.endpoint = endpoint
        self.lock = asyncio.Lock()

    def _write(self, frame):
        for pos in range(0, len(frame), 4095):
            chunk = frame[pos:pos + 4095]
            if len(chunk) % self.endpoint.wMaxPacketSize == 0:
                chunk += b"\n"
            written = self.endpoint.write(chunk, timeout=1500)
            if written != len(chunk):
                return False
        return True

    async def send(self, kind, token="", payload=b""):
        frame = b"\nU1" + kind + token.encode("ascii") + base64.b64encode(payload) + b"\n"
        async with self.lock:
            while True:
                try:
                    if await asyncio.to_thread(self._write, frame):
                        return
                except USBTimeoutError:
                    pass
                await asyncio.sleep(0.25)


class PhoneInput:
    def __init__(self, listen=True):
        self.loop = asyncio.get_running_loop() if listen else None
        self.events = asyncio.Queue()
        self.pending = None

    def feed(self, packet):
        for value in packet:
            if value == ord("!"):
                self.pending = bytearray()
            elif value == ord("?"):
                self.pending = None
                if self.loop:
                    self.loop.call_soon_threadsafe(self.events.put_nowait, "?")
            elif self.pending is not None:
                if value == 10 and len(self.pending) == 32:
                    token = self.pending.decode("ascii")
                    if self.loop:
                        self.loop.call_soon_threadsafe(self.events.put_nowait, token)
                    self.pending = None
                elif value in b"0123456789abcdef" and len(self.pending) < 32:
                    self.pending.append(value)
                else:
                    self.pending = None
            elif value in b"01":
                print(chr(value), flush=True)


def signature(path):
    info = path.lstat()
    if not stat.S_ISREG(info.st_mode):
        return None
    created = getattr(info, "st_birthtime_ns", info.st_ctime_ns)
    return info.st_dev, info.st_ino, info.st_size, info.st_mtime_ns, created


def preview(path):
    with path.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").digest()
        stream.seek(0)
        with Image.open(stream) as image:
            image.thumbnail((800, 800))
            image = ImageOps.exif_transpose(image).convert("RGB")
            buf = io.BytesIO()
            image.save(buf, "JPEG", quality=88)
            return digest, buf.getvalue()


class PhotoSync:
    def __init__(self, sender, events, folder=PHOTO_DIR):
        self.sender = sender
        self.events = events
        self.folder = folder
        self.previous = {}
        self.sent = {}
        self.failed = {}

    def scan(self):
        self.folder.mkdir(exist_ok=True)
        if self.folder.is_symlink() or os.path.realpath(self.folder) != str(self.folder):
            raise OSError("Photo folder must be a local directory")
        found = {}
        for path in self.folder.iterdir():
            if path.suffix.lower() not in EXTENSIONS:
                continue
            try:
                version = signature(path)
                if version and version[2]:
                    found[path] = version
            except FileNotFoundError:
                pass
        return dict(sorted(found.items(), key=lambda entry: entry[1][-1]))

    def delete(self, token):
        for path, (version, key, digest) in self.sent.items():
            if key != token:
                continue
            try:
                if self.scan().get(path) == version:
                    with path.open("rb") as stream:
                        same = hashlib.file_digest(stream, "sha256").digest() == digest
                    if same and signature(path) == version:
                        path.unlink()
            except FileNotFoundError:
                pass
            except OSError as exc:
                print(f"Cannot delete {path.name}: {exc}", file=sys.stderr)
            return

    async def update(self):
        current = await asyncio.to_thread(self.scan)
        for path, (version, token, _) in list(self.sent.items()):
            if current.get(path) != version:
                await self.sender.send(b"D", token)
                del self.sent[path]
        self.failed = {p: v for p, v in self.failed.items() if current.get(p) == v}
        for path, version in current.items():
            if not self.events.empty():
                break
            if path in self.sent or self.previous.get(path) != version or self.failed.get(path) == version:
                continue
            try:
                digest, data = await asyncio.to_thread(preview, path)
                if signature(path) != version:
                    continue
            except (FileNotFoundError, PermissionError):
                continue
            except (OSError, ValueError, Image.DecompressionBombError, SyntaxError) as exc:
                self.failed[path] = version
                print(f"Cannot read {path.name}: {exc}", file=sys.stderr)
                continue
            token = secrets.token_hex(16)
            self.sent[path] = (version, token, digest)
            await self.sender.send(b"P", token, data)
        self.previous = current

    async def run(self):
        event = "?"
        while True:
            if event == "?":
                self.sent.clear()
                await self.sender.send(b"R")
            elif event:
                await asyncio.to_thread(self.delete, event)
            await self.update()
            try:
                event = await asyncio.wait_for(self.events.get(), 0.4)
            except asyncio.TimeoutError:
                event = None
