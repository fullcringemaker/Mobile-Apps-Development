import asyncio
import errno
import os
import platform
import shutil
import subprocess
import time
from contextlib import nullcontext
from dataclasses import dataclass, field
from enum import Enum
from pathlib import Path
from threading import Event
from typing import Optional
import serial
from serial.tools import list_ports

import typer
from prompt_toolkit import HTML, PromptSession
from prompt_toolkit.patch_stdout import patch_stdout
from rich.console import Console
import sys

import usb.util
from usb.core import Device, Endpoint

if sys.platform == 'win32':
    from libusb_package import find
else:
    from usb.core import find

if platform.system() == 'Darwin' and 'arm' in platform.platform():
    os.environ['DYLD_LIBRARY_PATH'] = '/opt/homebrew/lib'


def is_accessory(dev):
    return dev.idVendor == 0x18D1 and dev.idProduct in (0x2D00, 0x2D01, 0x2D04, 0x2D05)


def is_phone(dev):
    if is_accessory(dev) or (dev.idVendor, dev.idProduct) == (0x22D9, 0x2769):
        return True
    try:
        # Android debug interface, identifiable without opening the device.
        return any((i.bInterfaceClass, i.bInterfaceSubClass, i.bInterfaceProtocol)
                   == (0xFF, 0x42, 0x01) for i in dev[0])
    except (usb.core.USBError, IndexError, NotImplementedError):
        return False


def open_phone(dev):
    try:
        return dev.get_active_configuration()
    except usb.core.USBError as exc:
        if sys.platform != 'win32' or exc.errno != errno.EACCES:
            raise
        # WinUSB allows only one owner. Do not interrupt other ADB devices.
        sdk = os.environ.get('ANDROID_HOME') or Path(os.environ['LOCALAPPDATA']) / 'Android/Sdk'
        adb = Path(sdk) / 'platform-tools/adb.exe'
        if not adb.is_file():
            adb = shutil.which('adb')
        if not adb:
            raise

        def run_adb(*args):
            return subprocess.run([adb, *args], capture_output=True, timeout=5, text=True)

        devices = run_adb('devices').stdout.strip().splitlines()[1:]
        if len(devices) != 1 or run_adb('-d', 'get-state').stdout.strip() != 'device':
            raise
        if run_adb('kill-server').returncode != 0:
            raise
        time.sleep(0.2)
        return dev.get_active_configuration()


def device_name(dev):
    try:
        if dev.product:
            return dev.product
    except (usb.core.USBError, ValueError, NotImplementedError):
        pass
    return f'{dev.idVendor:04X}:{dev.idProduct:04X}'


class AppMode(Enum):
    Write = 'write'
    Read = 'read'
    WriteArduino = 'write-arduino'


@dataclass
class App:
    device: Optional[Device] = None
    console: Optional[Console] = field(default_factory=Console)

    def select_device(self):
        waiting = False
        while True:
            phones = list(find(find_all=True, custom_match=is_phone))
            if len(phones) == 1:
                self.device = phones[0]
                try:
                    open_phone(self.device)
                except (NotImplementedError, usb.core.USBError) as exc:
                    if isinstance(exc, usb.core.USBError) and exc.errno != errno.ENODEV:
                        raise
                    usb.util.dispose_resources(self.device)
                else:
                    self.console.print(fr'[bold blue]Single device is available, using [bold green]{device_name(self.device)}')
                    return
            if not waiting:
                self.console.print(r'[bold blue]Waiting for devices...')
                waiting = True
            time.sleep(1)

    def prepare_device(self):
        for command_name, command in [
            ('Verifying protocol', self.set_protocol),
            ('Sending accessory parameters', self.send_accessory_parameters),
            ('Triggering accessory mode', self.set_accessory_mode),
        ]:
            self.console.print(f'{command_name}......... ', end='')
            try:
                if is_accessory(self.device):
                    self.device.get_active_configuration()
                else:
                    command()
            except Exception:
                self.console.print('[bold red]FAIL')
                self.console.print_exception()
                sys.exit(1)
            else:
                self.console.print('[bold green]OK')

    def set_protocol(self):
        ret = self.device.ctrl_transfer(0xC0, 51, 0, 0, 2)
        if len(ret) != 2 or int.from_bytes(ret, 'little') == 0:
            raise ValueError('Invalid Android accessory protocol version')

    def send_accessory_parameters(self):
        def send_string(str_id, str_val):
            payload = str_val.encode('utf-8') + b'\0'
            ret = self.device.ctrl_transfer(0x40, 52, 0, str_id, payload)
            if ret != len(payload):
                raise ValueError('Received non-valid response')
            return

        send_string(0, 'dvpashkevich')
        send_string(1, 'PyAndroidCompanion')
        send_string(2, 'A Python based Android accessory companion')
        send_string(3, '0.1.0')
        send_string(4, 'https://github.com/alien-agent/USB-Communicator-Script')
        send_string(5, '0000-0000-0000')
        return

    def set_accessory_mode(self):
        bus, ports = self.device.bus, self.device.port_numbers
        ret = self.device.ctrl_transfer(0x40, 53, 0, 0, b'')
        usb.util.dispose_resources(self.device)
        if ret:
            raise ValueError('Failed to trigger accessory mode')
        # The phone gets a new USB address when switching to accessory mode.
        deadline = time.monotonic() + 15
        while time.monotonic() < deadline:
            time.sleep(0.25)
            matches = [dev for dev in find(find_all=True, custom_match=is_accessory)
                       if not ports or (dev.bus, dev.port_numbers) == (bus, ports)]
            if len(matches) == 1:
                self.device = matches[0]
                try:
                    open_phone(self.device)
                except (usb.core.USBError, NotImplementedError):
                    usb.util.dispose_resources(self.device)
                    continue
                return
        raise ValueError('Device gone missing after accessory mode trigger, please restart')

    def endpoint(self, direction) -> Endpoint:
        # AOA uses the first interface. An optional second interface belongs to ADB.
        intf = self.device.get_active_configuration()[(0, 0)]
        endpoint = usb.util.find_descriptor(
            intf,
            custom_match=lambda ep: usb.util.endpoint_type(ep.bmAttributes) == usb.util.ENDPOINT_TYPE_BULK
            and usb.util.endpoint_direction(ep.bEndpointAddress) == direction
        )
        if endpoint is None:
            raise ValueError('Missing USB accessory bulk endpoint')
        return endpoint

    def accept_data(self, stop=None):
        ep_in = self.endpoint(usb.util.ENDPOINT_IN)
        while stop is None or not stop.is_set():
            try:
                data = ep_in.read(ep_in.wMaxPacketSize, timeout=250)
                for value in data:
                    print(chr(value), flush=True)
            except usb.core.USBTimeoutError:
                continue
            except usb.core.USBError as e:
                if e.errno in (errno.ENODEV, errno.EPIPE):
                    self.console.print('Disconnecting device......... ')
                    break
                print("failed to send IN transfer")
                print(e)
                break
            except KeyboardInterrupt:
                self.console.print('Disconnecting device......... ')
                break

    async def write(self, prompt=None):
        ep_out = self.endpoint(usb.util.ENDPOINT_OUT)
        while True:
            try:
                if prompt:
                    message = await prompt.prompt_async()
                elif sys.stdin.isatty():
                    message = self.console.input('[bold blue]Write: ')
                else:
                    message = await asyncio.to_thread(self.console.input, '[bold blue]Write: ')
            except (KeyboardInterrupt, EOFError):
                break
            payload = message.encode('utf-8')
            try:
                if payload and await asyncio.to_thread(ep_out.write, payload) != len(payload):
                    raise IOError('Incomplete USB transfer')
            except usb.core.USBError as e:
                if e.errno not in (errno.ENODEV, errno.EPIPE):
                    raise
                self.console.print('Disconnecting device......... ')
                break

    async def communicate(self):
        # A single USB session has independent bulk IN and OUT endpoints.
        stop = Event()
        prompt = None
        if sys.stdin.isatty() and sys.stdout.isatty():
            prompt = PromptSession(HTML('<b><ansiblue>Write: </ansiblue></b>'))
        # Redraw partially typed input below each incoming message.
        with patch_stdout() if prompt else nullcontext():
            reader = asyncio.create_task(asyncio.to_thread(self.accept_data, stop))
            writer = asyncio.create_task(self.write(prompt))
            try:
                await asyncio.wait((reader, writer), return_when=asyncio.FIRST_COMPLETED)
            finally:
                stop.set()
                if not writer.done():
                    writer.cancel()
                await asyncio.gather(writer, return_exceptions=True)
                await reader
            if not writer.cancelled():
                writer.result()

    def write_arduino(self):
        ports = list(list_ports.comports())
        target_port = None
        for p in ports:
            if 'usb' in str(p.usb_info()).lower():
                target_port = p
        if target_port is None:
            self.console.print('[bold red]No USB ports found!')
            sys.exit(1)
        self.console.print(f'[bold blue]Writing to {target_port.device}')

        while True:
            user_input = input()
            if user_input in ['0', '1']:
                with serial.Serial(target_port.device, 9600) as ser:
                    ser.write(user_input.encode())


def main(mode: Optional[AppMode] = typer.Option(None, '--mode')):
    app = App()
    if mode == AppMode.WriteArduino:
        app.write_arduino()
    else:
        try:
            app.select_device()
            app.prepare_device()
            if mode == AppMode.Write:
                asyncio.run(app.write())
            else:
                app.console.print('[bold blue]Accepting data...')
                if mode == AppMode.Read:
                    app.accept_data()
                else:
                    asyncio.run(app.communicate())
        finally:
            if app.device is not None:
                usb.util.dispose_resources(app.device)


if __name__ == "__main__":
    if len(sys.argv) == 2 and sys.argv[1] in [mode.value for mode in AppMode]:
        sys.argv.insert(1, '--mode')
    typer.run(main)
