#!/usr/bin/env python3
"""가상 디스플레이에 Chromium 을 headless 없이 띄우고, loopback CDP 를 브라우저 망으로 잇는다.

세 자식(가상 디스플레이, Chromium, CDP 중계) 가운데 하나가 끝나면 모두 멈춘다.
headless 로 되돌리는 설정은 두지 않는다(ADR-20261207 / browser-image-headful).
"""

import fcntl
import os
import select
import signal
import subprocess
import sys
import time


# Chrome은 정상 종료에서도 이 잠금을 남긴다. 잠금에는 앞 컨테이너의 호스트 이름이 적혀 있어,
# 지우지 않으면 다음 컨테이너의 Chrome이 다른 컴퓨터가 쓰는 프로필로 보고 종료 코드 21로 끝난다.
SINGLETONS = ("SingletonLock", "SingletonSocket", "SingletonCookie")
# 프로필을 쓰는 컨테이너가 쥐는 파일 잠금이다. bind mount는 호스트의 같은 파일이라 컨테이너 사이에서도 걸리고,
# 프로세스가 SIGKILL로 끝나도 커널이 풀어 준다.
PROFILE_LOCK = ".container-lock"
# 다른 컨테이너가 이 프로필을 쓰고 있어 시작하지 않았다.
PROFILE_BUSY = 75
# 가상 디스플레이가 정한 시간 안에 준비되지 않았다.
DISPLAY_FAILED = 70
# 화면과 창의 크기다. 크기를 정하지 않으면 새 탭이 좁은(모바일) 배치로 열려 구매 단추 같은 요소를 찾지 못했다.
SCREEN_WIDTH, SCREEN_HEIGHT = 1920, 1080
WINDOW_SIZE = f"{SCREEN_WIDTH},{SCREEN_HEIGHT}"
DISPLAY_TIMEOUT_SECONDS = 10
# 끌 때 Chromium 이 프로필을 정상 종료로 남길 시간이다. 그 뒤에 중계와 가상 디스플레이를 끈다.
# 가상 디스플레이를 먼저 끄면 Chromium 이 X 연결을 잃고 비정상 종료해 「이전 세션 이어서 열기」 가 흔들린다.
CHROMIUM_STOP_SECONDS = 8
# 렌더러 프로세스 수의 상한이다. 운영 컨테이너는 프로세스(스레드 포함) 수 한도 512 를 받는다(값은 운영 저장소가 갖는다).
# 2026-12-08 운영에서 한도에 닿았을 때 렌더러 20개가 스레드 407개(하나에 약 20개)를 썼고, 렌더러 밖 Chromium 프로세스가 약 100개를 썼다.
# 그 100개와 중계(연결마다 스레드 2개), 시작 스크립트, Xvfb 를 빼면 렌더러에 남는 자리는 약 17개다.
# 무거운 페이지에서 렌더러 하나의 스레드가 두 배로 느는 것을 감안해 그 절반인 8 로 둔다.
# 이 값은 느슨한 상한이다. 넘으면 Chromium 이 같은 사이트의 탭끼리만 렌더러를 함께 쓰고, 사이트 격리 때문에 서로 다른 사이트의 탭은
# 여전히 렌더러를 따로 띄운다. 그래서 다른 사이트 탭이 많으면 8개를 넘을 수 있고, 켤 때 복원된 탭을 닫는 정리와 되살리기 상한이 함께 막는다.
RENDERER_PROCESS_LIMIT = 8


def hold_profile(profile):
    """프로필 잠금을 쥐고 그 fd를 돌려준다. 다른 컨테이너가 쥐고 있으면 None이다. fd는 끝날 때까지 연 채로 둔다."""
    fd = os.open(os.path.join(profile, PROFILE_LOCK), os.O_RDWR | os.O_CREAT | os.O_NOFOLLOW, 0o600)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        os.close(fd)
        return None
    return fd


def clear_singletons(profile):
    """프로필 잠금을 쥔 뒤에만 부른다. 앞 컨테이너가 남긴 Chrome 잠금을 링크를 따라가지 않고 지운다."""
    for name in SINGLETONS:
        try:
            os.unlink(os.path.join(profile, name))
        except FileNotFoundError:
            pass
        except OSError as error:
            # 지우지 못하면 Chrome이 스스로 판단하게 둔다. 남아 있으면 종료 코드 21이다
            print(f"singleton cleanup failed: {name} {type(error).__name__}", file=sys.stderr, flush=True)


def xvfb_command(ready_fd):
    """가상 디스플레이 명령. 번호는 Xvfb 가 빈 것을 골라 준비가 끝나면 ready_fd 에 적는다. TCP 로는 받지 않는다."""
    return ["Xvfb", "-displayfd", str(ready_fd), "-screen", "0", f"{SCREEN_WIDTH}x{SCREEN_HEIGHT}x24", "-nolisten", "tcp"]


def wait_display(read_fd, child, timeout):
    """Xvfb 가 적은 디스플레이 번호를 읽어 `:<번호>` 로 돌려준다. 그 전에 끝나거나 시간이 지나면 None 이다."""
    deadline = time.monotonic() + timeout
    data = b""
    while b"\n" not in data:
        remaining = deadline - time.monotonic()
        if remaining <= 0 or child.poll() is not None:
            return None
        ready, _, _ = select.select([read_fd], [], [], min(remaining, 0.2))
        if ready:
            chunk = os.read(read_fd, 32)
            if not chunk:
                return None
            data += chunk
    number = data.split(b"\n", 1)[0].strip()
    return ":" + number.decode() if number.isdigit() else None


def start_display():
    """가상 디스플레이를 띄우고 (자식, DISPLAY 값)을 돌려준다. 준비되지 않으면 DISPLAY 값이 None 이다."""
    read_fd, write_fd = os.pipe()
    try:
        child = subprocess.Popen(xvfb_command(write_fd), pass_fds=(write_fd,),
                                 stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    finally:
        os.close(write_fd)
    try:
        return child, wait_display(read_fd, child, DISPLAY_TIMEOUT_SECONDS)
    finally:
        os.close(read_fd)


def chromium_command(profile, port):
    """Chromium 실행 인자. headless 와 User-Agent 덮어쓰기 없이 실제 창으로 띄워 식별을 사실대로 둔다."""
    return [
        "chromium", "--no-sandbox", f"--user-data-dir={profile}",
        "--window-position=0,0", f"--window-size={WINDOW_SIZE}",
        # 그래픽 장치가 없는 가상 디스플레이에서는 WebGL 이 꺼진다. WebGL 만 headless 때처럼 SwiftShader 로 그린다.
        # --use-angle=swiftshader 는 화면 합성까지 SwiftShader 로 돌려 같은 페이지에서 CPU 를 약 5배 썼다(2026-12-07 측정)
        "--enable-unsafe-swiftshader",
        f"--renderer-process-limit={RENDERER_PROCESS_LIMIT}",
        "--remote-debugging-address=127.0.0.1", f"--remote-debugging-port={port + 1}",
        "--no-first-run", "--no-default-browser-check", "--disable-background-networking",
        "--disable-sync", "--disable-component-update", "--password-store=basic",
        "about:blank",
    ]


def stop_children(named):
    """Chromium 을 먼저 끄고 기다린 뒤 나머지를 끈다. 끝나지 않으면 강제로 끝낸다."""
    order = [child for name, child in named if name == "chromium"] + [child for name, child in named if name != "chromium"]
    for child in order:
        if child.poll() is None:
            child.terminate()
            try:
                child.wait(timeout=CHROMIUM_STOP_SECONDS)
            except subprocess.TimeoutExpired:
                child.kill()
                child.wait()


def main():
    os.umask(0o077)
    # 프로필 경로는 우리 환경 값이라 이미지가 빌드 인자로 받아 넘긴다
    profile = os.environ["BROWSER_PROFILE_DIR"]
    if hold_profile(profile) is None:
        print("browser profile is used by another container", file=sys.stderr, flush=True)
        return PROFILE_BUSY
    clear_singletons(profile)
    port = int(os.environ["BROWSER_CDP_PORT"])
    named = []
    stopping = []

    def request_stop(*_):
        stopping.append(True)

    signal.signal(signal.SIGTERM, request_stop)
    signal.signal(signal.SIGINT, request_stop)
    try:
        display_child, display = start_display()
        named.append(("xvfb", display_child))
        if display is None:
            print("virtual display did not start", file=sys.stderr, flush=True)
            return DISPLAY_FAILED
        # 가상 디스플레이를 기다리는 동안 끄라는 신호가 왔으면 Chromium 을 띄우지 않는다
        if stopping:
            return 0
        named.append(("chromium", subprocess.Popen(
            chromium_command(profile, port), env={**os.environ, "DISPLAY": display},
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)))
        # 중계의 오류 출력은 그대로 컨테이너 로그로 둔다. 연결을 닫은 까닭의 종류만 적고 내용은 적지 않는다
        named.append(("cdp-relay", subprocess.Popen([
            "python3", "/usr/local/bin/cdp-relay.py", "--port", str(port),
            "--allow", os.environ["BROWSER_BACKEND_ADDRESS"],
        ], stdout=subprocess.DEVNULL)))
        while not stopping and all(child.poll() is None for _, child in named):
            time.sleep(0.2)
        if stopping:
            return 0
        # 끝난 자식의 이름과 종료 코드만 남긴다. Chrome 출력은 남기지 않는다
        for name, child in named:
            if child.returncode is not None:
                print(f"browser child exited: {name} code={child.returncode}", file=sys.stderr, flush=True)
        return next((child.returncode for _, child in named if child.returncode), 0)
    finally:
        stop_children(named)


if __name__ == "__main__":
    raise SystemExit(main())
