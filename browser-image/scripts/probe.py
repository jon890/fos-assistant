#!/usr/bin/env python3
"""브라우저 이미지를 합성 망과 빈 프로필로 띄워 CDP 와 화면, 접속 제한, 자원 사용량을 확인하고 모두 지운다.

CI 의 이미지 검사와 사람이 하는 로컬 측정이 함께 쓴다. 우리 환경의 값은 받지 않는다.
이미지는 --backend-address, --cdp-port, --profile-dir 을 빌드 인자로 넣어 만든 것이어야 한다.

  python3 browser-image/scripts/probe.py --image <태그> --subnet <망> --backend-address <망 안 주소> --cdp-port <포트> \
      --profile-dir <컨테이너 안 프로필 경로> \
      [--url <주소> ...] [--settle 초] [--idle 초] [--shm-mb MB] [--memory-mb MB]

출력은 JSON 줄이다. 확인이 실패하면 종료 코드 1 이다. 열어 본 화면의 글자는 내지 않고 제목과 상태 코드만 낸다.
"""

import argparse
import ipaddress
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time
import uuid


# 이미지 안의 python3 로 돌리는 CDP 손님이다. backend 자리(허용 주소)에서 브라우저에 붙는다.
CLIENT = r'''
import base64, http.client, json, os, socket, struct, time
address, port = os.environ["PROBE_ADDRESS"], int(os.environ["PROBE_PORT"])
urls = json.loads(os.environ["PROBE_URLS"])
settle = float(os.environ["PROBE_SETTLE"])

def get(path):
    connection = http.client.HTTPConnection(address, port, timeout=5)
    connection.request("GET", path, headers={"Host": "localhost"})
    response = connection.getresponse()
    assert response.status == 200, response.status
    return json.loads(response.read())

class Socket:
    def __init__(self, target):
        self.sock = socket.create_connection((address, port), timeout=30)
        key = base64.b64encode(os.urandom(16)).decode()
        self.sock.sendall((f"GET {target} HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                           f"Sec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\n\r\n").encode())
        head = b""
        while b"\r\n\r\n" not in head:
            head += self.sock.recv(1)
        assert head.startswith(b"HTTP/1.1 101"), head[:40]
        self.next_id = 0
        self.events = []

    def receive(self, size):
        data = b""
        while len(data) < size:
            chunk = self.sock.recv(size - len(data))
            assert chunk, "socket closed"
            data += chunk
        return data

    def frame(self):
        payload = b""
        while True:
            first, second = self.receive(2)
            size = second & 127
            if size == 126:
                size = struct.unpack(">H", self.receive(2))[0]
            elif size == 127:
                size = struct.unpack(">Q", self.receive(8))[0]
            payload += self.receive(size)
            if first & 0x80:
                return json.loads(payload)

    def send(self, method, params=None):
        self.next_id += 1
        body = json.dumps({"id": self.next_id, "method": method, "params": params or {}}).encode()
        mask = os.urandom(4)
        if len(body) < 126:
            head = bytes([0x81, 0x80 | len(body)])
        elif len(body) < 65536:
            head = bytes([0x81, 0x80 | 126]) + struct.pack(">H", len(body))
        else:
            head = bytes([0x81, 0x80 | 127]) + struct.pack(">Q", len(body))
        self.sock.sendall(head + mask + bytes(value ^ mask[index % 4] for index, value in enumerate(body)))
        while True:
            message = self.frame()
            if message.get("id") == self.next_id:
                assert "error" not in message, message["error"]
                return message["result"]
            self.events.append(message)

    def wait_event(self, method, seconds):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            for index, event in enumerate(self.events):
                if event.get("method") == method:
                    return self.events.pop(index)
            self.sock.settimeout(max(deadline - time.monotonic(), 0.01))
            try:
                self.events.append(self.frame())
            except (TimeoutError, socket.timeout):
                break
            finally:
                self.sock.settimeout(30)
        return None

    def drain(self, seconds):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            self.sock.settimeout(max(deadline - time.monotonic(), 0.01))
            try:
                self.events.append(self.frame())
            except (TimeoutError, socket.timeout):
                break
        self.sock.settimeout(30)

def evaluate(page, expression):
    return page.send("Runtime.evaluate", {"expression": expression, "returnByValue": True})["result"].get("value")

version = get("/json/version")
target = next(item for item in get("/json/list") if item["type"] == "page")
page = Socket("/devtools/page/" + target["id"])
identity = evaluate(page, """JSON.stringify({
  userAgent: navigator.userAgent, webdriver: navigator.webdriver, platform: navigator.platform,
  brands: (navigator.userAgentData && navigator.userAgentData.brands || []).map(b => b.brand),
  screen: [screen.width, screen.height], inner: [innerWidth, innerHeight], outer: [outerWidth, outerHeight],
  renderer: (() => { try { const gl = document.createElement('canvas').getContext('webgl');
    const ext = gl && gl.getExtension('WEBGL_debug_renderer_info');
    return ext ? gl.getParameter(ext.UNMASKED_RENDERER_WEBGL) : (gl ? 'webgl' : null); } catch (e) { return null; } })()
})""")
result = {"browser": version["Browser"], "identity": json.loads(identity)}
result["screenshot_bytes"] = len(base64.b64decode(page.send("Page.captureScreenshot", {"format": "png"})["data"]))
page.send("Page.enable")
page.send("Page.startScreencast", {"format": "jpeg", "quality": 60, "everyNthFrame": 1})
evaluate(page, "document.body && (document.body.style.background = '#'+Math.floor(Math.random()*16777215).toString(16)), 1")
frame = page.wait_event("Page.screencastFrame", 10)
if frame:
    page.send("Page.screencastFrameAck", {"sessionId": frame["params"]["sessionId"]})
    metadata = frame["params"]["metadata"]
    result["screencast"] = {"bytes": len(base64.b64decode(frame["params"]["data"])),
                            "device": [metadata["deviceWidth"], metadata["deviceHeight"]]}
else:
    result["screencast"] = None
page.send("Page.stopScreencast")
page.send("Network.enable")
pages = []
for url in urls:
    page.events.clear()
    frame_id = page.send("Page.navigate", {"url": url}).get("frameId")
    page.drain(settle)
    document = next((event["params"]["response"] for event in page.events
                     if event.get("method") == "Network.responseReceived" and event["params"].get("type") == "Document"
                     and event["params"].get("frameId") == frame_id), None)
    headers = {key.lower(): value for key, value in (document or {}).get("headers", {}).items()}
    failed_frames = sum(1 for event in page.events if event.get("method") == "Network.responseReceived"
                        and event["params"].get("type") == "Document" and event["params"].get("frameId") != frame_id
                        and event["params"]["response"]["status"] >= 400)
    pages.append({"url": url, "status": document and document["status"], "server": headers.get("server"),
                  "failed_frames": failed_frames,
                  "title": (evaluate(page, "document.title") or "")[:80],
                  "brands": evaluate(page, "navigator.userAgentData ? navigator.userAgentData.brands.map(b => b.brand) : null")})
result["pages"] = pages
print(json.dumps(result, ensure_ascii=False))
'''

# 허용 주소가 아닌 자리에서 중계와 Chrome 의 loopback 포트에 닿아 본다. 둘 다 거절돼야 한다.
DENIED = r'''
import http.client, os, socket
address, port = os.environ["PROBE_ADDRESS"], int(os.environ["PROBE_PORT"])
try:
    connection = http.client.HTTPConnection(address, port, timeout=3)
    connection.request("GET", "/json/version", headers={"Host": "localhost"})
    connection.getresponse()
except (OSError, http.client.HTTPException):
    print("peer_cdp: rejected")
else:
    raise AssertionError("peer CDP was accepted")
try:
    socket.create_connection((address, port + 1), timeout=2)
except OSError:
    print("direct_chrome_cdp: rejected")
else:
    raise AssertionError("loopback CDP was exposed")
'''

# 측정 컨테이너의 로그는 남기지 않는다.
QUIET = ["--log-driver", "none"]


def docker(*args, **kwargs):
    return subprocess.check_output(["docker", *args], text=True, **kwargs).strip()


def emit(value):
    print(json.dumps(value, ensure_ascii=False), flush=True)


def cgroup(identifier):
    """컨테이너 cgroup 의 메모리, 프로세스 수, CPU 누적 사용 시간을 읽는다."""
    script = ("from pathlib import Path; import json; r=lambda k: Path('/sys/fs/cgroup/'+k).read_text().strip();"
              "cpu=dict(line.split() for line in r('cpu.stat').splitlines());"
              "print(json.dumps({'memory_current': int(r('memory.current')), 'memory_peak': int(r('memory.peak')),"
              "'pids_current': int(r('pids.current')), 'cpu_usec': int(cpu['usage_usec'])}))")
    return json.loads(docker("exec", identifier, "python3", "-c", script))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--image", required=True)
    parser.add_argument("--subnet", required=True, type=ipaddress.IPv4Network)
    parser.add_argument("--backend-address", required=True, type=ipaddress.IPv4Address)
    parser.add_argument("--cdp-port", required=True, type=int)
    parser.add_argument("--profile-dir", required=True)
    parser.add_argument("--url", action="append", default=[])
    parser.add_argument("--settle", type=float, default=8, help="주소마다 열고 기다리는 초")
    parser.add_argument("--idle", type=float, default=10, help="다 연 뒤 CPU 사용률을 재는 초")
    parser.add_argument("--shm-mb", type=int)
    parser.add_argument("--memory-mb", type=int)
    args = parser.parse_args()
    browser_address = args.backend_address + 1
    peer_address = args.backend_address + 2
    if peer_address not in args.subnet:
        parser.error("backend address must leave two addresses in the subnet")
    network = "browser-probe-" + uuid.uuid4().hex[:12]
    identifier = None
    directory = tempfile.mkdtemp(prefix="browser-probe-")
    docker("network", "create", "--subnet", str(args.subnet), network)
    try:
        # 프로필 디렉터리를 이미지의 browser 사용자에게 준다. UID 는 이미지에 들어 있어 여기서 알 필요가 없다.
        mount = directory + ":" + args.profile_dir
        docker("run", "--rm", *QUIET, "--user", "0", "--entrypoint", "chown", "-v", mount,
               args.image, "browser:browser", args.profile_dir)
        limits = []
        if args.shm_mb:
            limits += ["--shm-size", f"{args.shm_mb}m"]
        if args.memory_mb:
            limits += ["--memory", f"{args.memory_mb}m", "--memory-swap", f"{args.memory_mb}m"]
        started = time.monotonic()
        # proxy 가 강제하는 격리(init, capability 없음, no-new-privileges, 재시작 없음)와 같게 띄운다.
        identifier = docker("run", "-d", *QUIET, "--init", "--network", network, "--ip", str(browser_address),
                            "--cap-drop", "ALL", "--security-opt", "no-new-privileges", "--restart", "no",
                            *limits, "-v", mount + ":rw", args.image)
        client_env = ["-e", f"PROBE_ADDRESS={browser_address}", "-e", f"PROBE_PORT={args.cdp_port}"]
        ready = None
        while time.monotonic() - started < 30 and ready is None:
            try:
                ready = docker("run", "--rm", *QUIET, "--network", network, "--ip", str(args.backend_address),
                               "--entrypoint", "python3", *client_env, args.image, "-c",
                               "import http.client,os; c=http.client.HTTPConnection(os.environ['PROBE_ADDRESS'],"
                               "int(os.environ['PROBE_PORT']),timeout=2); c.request('GET','/json/version',headers={'Host':'localhost'});"
                               "assert c.getresponse().status==200", stderr=subprocess.DEVNULL)
            except subprocess.CalledProcessError:
                time.sleep(.5)
        if ready is None:
            raise RuntimeError("CDP did not answer within 30 seconds")
        emit({"ready_seconds": round(time.monotonic() - started, 2)})
        emit({"after_start": cgroup(identifier)})
        result = json.loads(docker(
            "run", "--rm", "-i", *QUIET, "--network", network, "--ip", str(args.backend_address),
            "--entrypoint", "python3", *client_env, "-e", "PROBE_URLS=" + json.dumps(args.url),
            "-e", f"PROBE_SETTLE={args.settle}", args.image, "-", input=CLIENT))
        emit(result)
        before = cgroup(identifier)
        time.sleep(args.idle)
        after = cgroup(identifier)
        emit({"after_pages": after,
              "idle_cpu_percent": round((after["cpu_usec"] - before["cpu_usec"]) / (args.idle * 10 ** 4), 1)})
        emit({"rejections": docker(
            "run", "--rm", "-i", *QUIET, "--network", network, "--ip", str(peer_address), "--cap-drop", "ALL",
            "--security-opt", "no-new-privileges", "--entrypoint", "python3", *client_env, args.image, "-",
            input=DENIED).splitlines()})
        identity = result["identity"]
        problems = []
        brands = identity["brands"] + [brand for item in result["pages"] for brand in item["brands"] or []]
        if "Headless" in identity["userAgent"] or any("Headless" in brand for brand in brands):
            problems.append("headless marker in user agent")
        if identity["webdriver"] is not False:
            problems.append("navigator.webdriver is not false")
        if not result["screenshot_bytes"]:
            problems.append("empty screenshot")
        if not result["screencast"]:
            problems.append("no screencast frame")
        if problems:
            emit({"problems": problems})
            return 1
        return 0
    finally:
        if identifier:
            docker("rm", "-f", identifier)
        # 이미지 사용자 소유로 남은 프로필 파일은 호스트 사용자가 지우지 못할 수 있어 컨테이너 안에서 지운다.
        # 폴더 자체도 호스트 사용자에게 돌려준다. Linux 의 /tmp 는 sticky 라 주인만 폴더를 지울 수 있다.
        mount_back = ["docker", "run", "--rm", *QUIET, "--user", "0", "-v", directory + ":" + args.profile_dir]
        subprocess.run([*mount_back, "--entrypoint", "find", args.image, args.profile_dir, "-mindepth", "1", "-delete"], check=False)
        subprocess.run([*mount_back, "--entrypoint", "chown", args.image, f"{os.getuid()}:{os.getgid()}", args.profile_dir], check=False)
        try:
            Path(directory).rmdir()
        finally:
            docker("network", "rm", network)


if __name__ == "__main__":
    sys.exit(main())
