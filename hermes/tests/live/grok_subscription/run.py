"""고정 Hermes 에서 사용자의 Grok 구독과 공용 로그인이 섞이지 않는지 잰다.

가짜 회사 서버가 받은 토큰을 센다. 실제 계정과 바깥 요청은 없다. 재는 것은
docs/features/admin/ai-subscription-providers/design.md 의 「구현 전에 잴 것」 이 갖는다.
"""

import asyncio
import contextlib
import json
import os
from pathlib import Path
import re
import secrets
import socket
import subprocess
import sys
import tempfile
import time
from types import ModuleType, SimpleNamespace
import urllib.error
import urllib.request

import yaml

from company import CHATGPT, DEVICE_CODE, FAILURES, GROK, LOGIN, RENEWED_SHARED, REPLY, company, jwt, owner

HERMES = Path(__file__).resolve().parents[3]
FOLDER = HERMES / "model-providers/grok-subscription"
MODEL = "grok-4.6"
DECLARATION = {**json.loads((FOLDER / "provider.json").read_text()), "models": [{"id": MODEL}], "modelsRead": True}
PROVIDER, TOKEN_ENV = DECLARATION["hermesProvider"], DECLARATION["credential"]["env"]
# 공용 실행이 쓰는 provider 와 모델이다.
SHARED = {"xai-oauth": (MODEL, GROK), "openai-codex": ("gpt-5.5", CHATGPT)}
SHARED_TOKENS = {name: jwt("shared-" + name) for name in SHARED}
SHARED_REFRESH = {name: "shared-refresh-" + name for name in SHARED}
# Hermes 가 받아 두는 모델 정보의 모양이다. 글만 받는 모델과 그림을 만드는 모델을 하나씩 둔다.
MODEL_INFO = {name: {"id": name, "reasoning": True, "tool_call": True, "modalities": {"input": inputs, "output": outputs},
                     "limit": {"context": 500000, "output": 64000}} for name, inputs, outputs in (
    (MODEL, ["text", "image"], ["text"]), ("grok-4.5", ["text", "image"], ["text"]), ("grok-text-1", ["text"], ["text"]),
    ("grok-imagine-image", ["text", "image"], ["image"]))}
TASKS = ("title_generation", "compression")


def dashboard():
    package = ModuleType("live_dashboard")
    package.__path__ = [str(HERMES / "plugins/dashboard-profile-api")]
    sys.modules[package.__name__] = package
    from live_dashboard import hermes_models, model_provider_credentials, model_providers, xai_login
    # 저장소의 선언 폴더를 읽는다. 배포 묶음은 이 폴더를 plugin 옆에 복사한다.
    model_providers.DECLARATION_ROOT = HERMES / "model-providers"
    return SimpleNamespace(tokens=model_provider_credentials, login=xai_login, models=hermes_models)


def shared_login():
    """루트의 공용 로그인이다. profile 에 로그인이 없으면 Hermes 가 이것을 읽는다."""
    return {"version": 1, "active_provider": "openai-codex", "providers": {
        name: {"tokens": {"access_token": SHARED_TOKENS[name], "refresh_token": SHARED_REFRESH[name]},
               "last_refresh": "2026-12-28T00:00:00Z", "auth_mode": "chatgpt"} for name in SHARED}}


def write_home(home, fallback=()):
    home.mkdir(parents=True, exist_ok=True)
    (home / "config.yaml").write_text(yaml.safe_dump({
        "model": {"provider": "openai-codex", "default": "gpt-5.5"}, "fallback_providers": list(fallback),
        # 장애 뒤에 몇 분까지 되풀이하는 기다림을 끈다. 그 앞의 재시도와 넘기기는 그대로 돈다.
        "agent": {"auto_recovery_cycles": 0}, "platform_toolsets": {"api_server": ["no_mcp"]}, "model_catalog": {"enabled": False},
        "auxiliary": {"title_generation": {"enabled": False}}}))
    # 기동 중 모델과 플러그인 목록을 최신화하는 외부 조회를 막는다.
    (home / "cache").mkdir()
    (home / "cache/plugin-catalog.json").write_text('{"entries": [], "removed": []}')
    (home / "models_dev_cache.json").write_text(json.dumps({"xai": {"id": "xai", "models": MODEL_INFO}}))


class Gateway:
    def __init__(self, port, key, process):
        self.base, self.key, self.process = f"http://127.0.0.1:{port}", key, process

    def call(self, path, body=None):
        request = urllib.request.Request(
            self.base + path, data=json.dumps(body).encode() if body else None,
            headers={"Authorization": f"Bearer {self.key}", "Content-Type": "application/json"})
        with urllib.request.urlopen(request, timeout=20) as response:
            return json.load(response)

    def wait(self, action, ready, seconds):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            assert self.process.poll() is None, f"gateway 종료 코드 {self.process.returncode}"
            try:
                result = action()
            except (ConnectionError, urllib.error.URLError) as error:
                if isinstance(error, urllib.error.HTTPError) and error.code != 503:
                    raise
            else:
                if ready(result):
                    return result
            time.sleep(0.1)
        raise AssertionError("gateway 응답 대기 시간 초과")

    def run(self, profile, provider=PROVIDER, model=MODEL, history=()):
        url = f"/p/{profile}/v1/runs"
        run_id = self.call(url, {"input": "fixture request", "provider": provider, "model": model,
                                "conversation_history": list(history)})["run_id"]
        return self.wait(lambda: self.call(f"{url}/{run_id}"),
                         lambda it: it["status"] in {"completed", "failed", "cancelled"}, 60)


@contextlib.contextmanager
def gateway(root):
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        port = listener.getsockname()[1]
    # 매 실행에 새로 만드는 로컬 테스트 인증 값이다.
    key = secrets.token_hex(24)
    profile_env = {"API_SERVER_KEY": key}
    for profile in (root / ".hermes/profiles").iterdir():
        with (profile / ".env").open("a") as env_file:
            env_file.writelines(f"{name}={value}\n" for name, value in profile_env.items())
    env = dict(os.environ, API_SERVER_ENABLED="true", API_SERVER_HOST="127.0.0.1", API_SERVER_PORT=str(port),
               GATEWAY_MULTIPLEX_PROFILES="true", **profile_env)
    log = root / "gateway.log"
    with log.open("w") as output, subprocess.Popen(
        [sys.executable, "-m", "hermes_cli.main", "gateway", "run"], env=env, stdout=output, stderr=subprocess.STDOUT,
    ) as process:
        try:
            live = Gateway(port, key, process)
            live.wait(lambda: live.call("/health"), bool, 60)
            yield live
        except BaseException:
            print(log.read_text()[-8000:], file=sys.stderr)
            raise
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


@contextlib.contextmanager
def seen(server):
    """이 블록 동안 회사 서버가 받은 모델 요청과 로그인 요청이다."""
    result, before = [], len(server.calls)
    yield result
    result.extend(call for call in server.calls[before:] if call.path.endswith("/responses") or call.host == LOGIN)


def used_shared(calls):
    """공용 로그인의 접근 토큰이나 갱신 토큰이 든 요청이다."""
    return [call[:2] for call in calls
            if call.token in {*SHARED_TOKENS.values(), RENEWED_SHARED} or any(token in call.body for token in SHARED_REFRESH.values())]


def failure_kind(result):
    """실패한 실행의 글을 선언의 `failures` 로 나눈다. Control Plane 과 같이 첫 번째로 맞는 항목이다."""
    text = "\n".join(str(result.get(field) or "") for field in ("output", "error"))
    return next((failure["kind"] for failure in DECLARATION["failures"] if re.search(failure["pattern"], text)), None)


# 토큰이 끝났다는 답이다. 주 실행은 토큰을 한 번 다시 읽는다.
REJECTED = ("401", "403-expired", "stream-expired")
# 공용으로 넘기는 설정이다. 운영의 profile 은 비워 두지만, 여기서는 플러그인만으로 막는지 보려고 채운다.
FALLBACK = [{"provider": provider, "model": model} for provider, (model, _) in SHARED.items()]
# 회사의 답마다 실행의 실패 글이 나뉘어야 하는 종류다.
KINDS = {"401": "AUTH", "402": "BILLING", "403": "AUTH", "403-quota": "QUOTA", "403-spending": "BILLING", "403-expired": "AUTH",
         "404": "MODEL_REJECTED", "429": "QUOTA", "stream-quota": "QUOTA", "stream-401": "AUTH",
         "stream-expired": "AUTH", "stream-429": "QUOTA", "stream-404": "MODEL_REJECTED", "stream-billing": "BILLING", "500": "OVERLOAD",
         "drop": "CONNECT_FAILED", "400": None}


class Measured:
    """칸마다 결과를 모은다. 하나가 틀려도 나머지를 잰 뒤 실패로 끝난다."""

    def __init__(self):
        self.rows = []

    def add(self, row, name, passed, detail=""):
        self.rows.append((row, name, passed))
        print(f"| {row} | {name} | {'통과' if passed else '틀림'} | {detail} |", flush=True)


def auxiliary(directory, runtime, task, timeout=20):
    """그 profile 에서 보조 호출을 한 번 일으킨다. 답이 왔는지 답한다."""
    from agent.auxiliary_client import call_llm
    from hermes_constants import reset_hermes_home_override, set_hermes_home_override
    token = set_hermes_home_override(str(directory))
    try:
        call_llm(task, main_runtime=runtime, messages=[{"role": "user", "content": "fixture"}], timeout=timeout)
        return True
    except Exception:
        return False
    finally:
        reset_hermes_home_override(token)


def forget_unhealthy():
    """앞선 실패로 쉬게 한 provider 의 기억을 지운다. 남으면 다음 칸이 요청을 보내지 않아 검사가 성립하지 않는다."""
    from agent import auxiliary_client
    auxiliary_client._reset_aux_unhealthy_cache()


def measure_auxiliary(measured, server, directory, token):
    """1. 보조 호출이 거절돼도 공용 로그인으로 가지 않는다."""
    runtimes = {"이름으로": {"provider": PROVIDER, "model": MODEL},
                "주소와 토큰까지": {"provider": PROVIDER, "model": MODEL, "base_url": f"https://{GROK}/v1", "api_key": token,
                              "api_mode": "codex_responses"}}
    for failure in (None, *FAILURES):
        server.failing = {token: failure} if failure else {}
        for how, runtime in runtimes.items():
            for task in TASKS:
                forget_unhealthy()
                with seen(server) as calls:
                    answered = auxiliary(directory, runtime, task, 1 if failure == "slow" else 20)
                personal = [call for call in calls if call.token == token]
                shared = used_shared(calls)
                passed = answered is (failure is None) and bool(personal) and not shared and len(personal) == len(calls)
                measured.add(1, f"보조 호출 {task} {how} {failure or '성공'}", passed,
                             f"개인 {len(personal)}건, 공용 {len(shared)}건" + (f" {shared}" if shared else ""))
    # 결제 거절은 Hermes 가 그 provider 의 보조 호출을 한동안 쉬게 한다. 쉬는 동안에도 공용으로 대신하지 않는다.
    server.failing = {token: "402"}
    forget_unhealthy()
    auxiliary(directory, runtimes["이름으로"], "compression")
    server.failing = {}
    with seen(server) as calls:
        auxiliary(directory, runtimes["이름으로"], "compression")
    measured.add(1, "402 뒤에 다시 부른 보조 호출", not used_shared(calls), f"공용 {len(used_shared(calls))}건")
    forget_unhealthy()


def measure_children(measured, directory, token):
    """하위 에이전트는 부모의 provider 를 이어받고, 도구가 띄운 프로세스의 환경에는 토큰이 없다."""
    from agent.subagents.routes import resolve_task_routes
    from hermes_constants import reset_hermes_home_override, set_hermes_home_override
    from terminal_backends.local import _sanitize_subprocess_env
    bound = set_hermes_home_override(str(directory))
    try:
        parent = SimpleNamespace(provider=PROVIDER, model=MODEL, base_url=f"https://{GROK}/v1", api_key=token,
                                 api_mode="codex_responses", request_overrides=None)
        routes, error = resolve_task_routes([{"goal": "fixture"}], {}, parent)
        inherited = error is None and routes[0].creds["provider"] is None and routes[0].creds["model"] is None
        passed_on = _sanitize_subprocess_env({TOKEN_ENV: token, "PATH": os.defpath})
    finally:
        reset_hermes_home_override(bound)
    measured.add(1, "하위 에이전트가 부모의 provider 를 이어받는다", inherited, str(error or "이어받음"))
    measured.add(5, "도구가 띄운 프로세스의 환경에 토큰이 없다", token not in passed_on.values() and "PATH" in passed_on)


def measure_login(measured, server, login, token):
    """대시보드 plugin 의 로그인, 갱신, 확인이 고정한 Hermes 의 상수와 함수로 끝까지 도는지 본다."""
    started = asyncio.run(login.start())
    measured.add("경로", "코드 받기", started["outcome"] == "STARTED" and started["expiresInSeconds"] == 900
                 and started["verificationUrl"].endswith("ABCD-1234"), started["outcome"])
    renewed = {"access_token": token, "refresh_token": "fixture-refresh", "expires_in": 900, "token_type": "Bearer"}
    server.logins = {
        DEVICE_CODE: [(400, {"error": "authorization_pending"}), (400, {"error": "slow_down"}), (400, {"error": "access_denied"}),
                      (400, {"error": "expired_token"}), (200, renewed)],
        "fixture-refresh": [(200, {**renewed, "refresh_token": "fixture-refresh-2"}), (400, {"error": "invalid_grant"}),
                            (403, {"error": "fixture forbidden"}), (503, {})]}
    polled = [asyncio.run(login.poll(started["login"]))["outcome"] for _ in range(5)]
    measured.add("경로", "승인 확인", polled == ["PENDING", "SLOW_DOWN", "DENIED", "EXPIRED", "APPROVED"], ", ".join(polled))
    refreshed = [asyncio.run(login.refresh("fixture-refresh"))["outcome"] for _ in range(4)]
    measured.add("경로", "갱신", refreshed == ["REFRESHED", "RELOGIN", "UNSUPPORTED", "UNAVAILABLE"], ", ".join(refreshed))
    expected = {None: "SUCCESS", "401": "AUTH", "402": "UNSUPPORTED", "403": "UNSUPPORTED", "403-quota": "UNSUPPORTED",
                "403-expired": "AUTH", "404": "MODEL_REJECTED", "429": "QUOTA", "stream-quota": "UNSUPPORTED",
                "stream-401": "AUTH", "stream-expired": "AUTH", "stream-404": "MODEL_REJECTED", "stream-429": "QUOTA", "400": "MODEL_REJECTED",
                "stream-billing": "UNSUPPORTED",
                "drop": "UNAVAILABLE", "500": "UNAVAILABLE"}
    for failure, outcome in expected.items():
        server.failing = {token: failure} if failure else {}
        with seen(server) as calls:
            answer = asyncio.run(login.verify(token, MODEL))
        measured.add("경로", f"구독 확인 {failure or '성공'}", answer == {"outcome": outcome} and len(calls) == 1, answer["outcome"])
    server.failing = {}


def measure_models(measured, reader):
    """Hermes 의 모델 목록에서 사진을 받는 글 모델만 남고, 뺀 모델에는 까닭이 있다."""
    listed = reader.catalog(DECLARATION["modelIdPattern"], 60)
    omitted = {model["id"]: model["reason"] for model in listed.omitted}
    efforts = {model["id"]: model["efforts"] for model in listed.models}
    measured.add("모델", "사진을 받는 모델만 목록에 둔다",
                 listed.read and efforts == {MODEL: ["low", "medium", "high", "xhigh"], "grok-4.5": ["low", "medium", "high"]}
                 and omitted == {"grok-composer-2.5-fast": "UNKNOWN", "grok-imagine-image": "NO_TEXT_OUTPUT",
                                 "grok-text-1": "NO_IMAGE_INPUT"}, f"{efforts} {omitted}")


def check(root, server, measured):
    home = root / ".hermes"
    path = f"{root}{os.pathsep}{os.defpath}"
    proxy = f"http://127.0.0.1:{server.server_port}"
    extra = {name: os.environ[name] for name in ("PYTHONPATH",) if os.environ.get(name)}
    os.environ.clear()
    os.environ.update(HOME=str(root), HERMES_HOME=str(home), PATH=path, TMPDIR=str(root), HTTP_PROXY=proxy, HTTPS_PROXY=proxy,
                      ALL_PROXY=proxy, NO_PROXY="127.0.0.1,localhost", SSL_CERT_FILE=str(server.certificate),
                      REQUESTS_CA_BUNDLE=str(server.certificate), **extra)
    write_home(home)
    (home / "auth.json").write_text(json.dumps(shared_login()))
    plugin = dashboard()
    api = plugin.tokens
    # 지금 profile 마다의 토큰과, 지금까지 쓴 토큰 전부다.
    tokens, issued = {}, set()

    def put(profile, token, revision):
        answer = json.loads(api._put(profile, DECLARATION, token, revision).body)
        assert answer["refused"] is False, answer
        tokens[profile] = token
        issued.add(token)
        return answer["changed"]

    # 주 실행은 답을 몇 분 기다리므로 `slow` 는 제한 시간을 줄 수 있는 보조 호출로만 잰다.
    failing = [name for name in FAILURES if name not in (*REJECTED, "slow")]
    names = ["main", *(f"{turn}-{name}" for turn in ("renew", "same") for name in REJECTED), "missing", "shared", "long",
             *(f"fail-{name}" for name in failing)]
    for profile in names:
        directory = home / "profiles" / profile
        # 짧은 400 은 플러그인이 Hermes 에 맡기므로 운영처럼 비운다.
        write_home(directory, () if profile in ("missing", "shared", "long", "fail-400") else FALLBACK)
        (directory / api.MANAGED_MARKER).touch()
        put(profile, jwt(profile), "first")
    missing = home / "profiles/missing/.env"
    missing.write_text(api._env_without(missing.read_text(), TOKEN_ENV))

    measure_auxiliary(measured, server, home / "profiles/main", tokens["main"])
    measure_children(measured, home / "profiles/main", tokens["main"])
    measure_login(measured, server, plugin.login, tokens["main"])
    measure_models(measured, plugin.models.XAI_READER)

    with seen(server) as calls:
        answered = auxiliary(home / "profiles/missing", {"provider": PROVIDER, "model": MODEL}, "compression")
    measured.add(1, "개인 토큰이 없는 보조 호출", not answered and not calls, f"요청 {len(calls)}건, 토큰 주인 {[owner(call.token) for call in calls]}")
    forget_unhealthy()

    with gateway(root) as live:
        def attempt(profile, provider=PROVIDER, model=MODEL, history=()):
            with seen(server) as calls:
                result = live.run(profile, provider, model, history)
            return result, calls

        def personal_only(calls, *allowed):
            return bool(calls) and all(call.host == GROK and call.token in allowed for call in calls)

        result, calls = attempt("main")
        measured.add(2, "주 실행이 개인 토큰으로 답한다",
                     result["status"] == "completed" and REPLY in str(result) and personal_only(calls, tokens["main"]), result["status"])

        measured.add(1, "회사가 요구하는 구독용 머리글이 붙는다",
                     bool(server.headers) and all(headers.get("x-xai-token-auth") for call, headers in zip(server.calls, server.headers)
                                                  if call.host == GROK and call.path.endswith("/responses")))

        # 2, 3. 도는 중에 토큰이 거절되면 그사이 `.env` 에 쓴 새 토큰으로 이어 간다.
        for failure in REJECTED:
            profile = f"renew-{failure}"
            old, new = tokens[profile], jwt(profile + "-renewed")
            server.failing[old] = failure

            def renew(call, profile=profile, old=old, new=new):
                if call.token == old and tokens[profile] == old:
                    put(profile, new, "second")

            server.hooks.append(renew)
            result, calls = attempt(profile)
            server.hooks.remove(renew)
            measured.add("2, 3", f"도는 중 {failure} 뒤에 새 토큰을 다시 읽어 답한다",
                         result["status"] == "completed" and [call.token for call in calls] == [old, new] and personal_only(calls, old, new),
                         f"{result['status']}, 요청 {len(calls)}건")
            profile = f"same-{failure}"
            server.failing[tokens[profile]] = failure
            result, calls = attempt(profile)
            measured.add("2, 3", f"{failure} 뒤에 토큰이 그대로면 실패로 끝난다",
                         result["status"] == "failed" and personal_only(calls, tokens[profile]) and failure_kind(result) == "AUTH",
                         f"요청 {len(calls)}건, {failure_kind(result)}")

        # 4. 토큰만 바꿔 다시 써도 등록이 남고, 다음 실행이 새 토큰을 쓴다.
        directory = home / "profiles/main"
        plugin = directory / "plugins/model-providers" / DECLARATION["plugin"]
        for turn in range(3):
            before = plugin.stat().st_ino, (directory / "config.yaml").stat().st_ino
            changed = put("main", jwt(f"main-{turn}"), f"turn-{turn}")
            result, calls = attempt("main")
            kept = before == (plugin.stat().st_ino, (directory / "config.yaml").stat().st_ino)
            measured.add("3, 4", f"토큰만 바꾼 쓰기 {turn + 1}번째 뒤의 실행",
                         changed and kept and result["status"] == "completed" and personal_only(calls, tokens["main"]), result["status"])

        # 주 실행의 실패도 공용 로그인으로 넘어가지 않는다.
        for failure in failing:
            profile = f"fail-{failure}"
            server.failing[tokens[profile]] = failure
            result, calls = attempt(profile)
            passed = result["status"] == "failed" and personal_only(calls, tokens[profile]) and failure_kind(result) == KINDS[failure]
            measured.add(1, f"주 실행 {failure}", passed, f"요청 {len(calls)}건, {failure_kind(result)}" + ("" if passed else f" {result}"))
        # 긴 대화의 짧은 400 은 길이 초과다. 대화를 줄여 다시 보내고, 그사이의 요약도 개인 토큰으로만 간다.
        server.failing[tokens["long"]] = "400"
        history = [{"role": role, "content": f"{turn} " + "fixture word " * 1700} for turn in range(20) for role in ("user", "assistant")]
        # 첫 요청이 이보다 짧으면 Hermes 가 보내기 전에 줄인 것이라, 400 을 받고 줄이는 길을 재지 못한다.
        long_body = 500_000
        server.hooks.append(lambda call: len(call.body) < long_body and server.failing.pop(tokens["long"], None))
        result, calls = attempt("long", history=history)
        server.hooks.pop()
        measured.add(1, "긴 대화의 짧은 400 뒤에 줄여서 다시 보낸다",
                     result["status"] == "completed" and personal_only(calls, tokens["long"]) and len(calls) > 1
                     and len(calls[0].body) >= long_body,
                     f"{result['status']}, 요청 크기 {[len(call.body) for call in calls]}")
        result, calls = attempt("missing")
        measured.add(1, "개인 토큰이 없으면 요청 없이 실패한다",
                     result["status"] == "failed" and not calls and failure_kind(result) == "CONNECT_FAILED",
                     f"요청 {len(calls)}건, {failure_kind(result)}")

        # 5. 공용 실행은 같은 profile 에 있는 개인 토큰을 쓰지 않는다. 공용이 거절돼도 같다.
        for provider, (model, host) in SHARED.items():
            for failure in (None, "401", "429"):
                # 갱신해 받은 공용 토큰도 거절한다. 거절하지 않으면 401 뒤에 공용이 스스로 이어 가 실패를 볼 수 없다.
                server.failing = dict.fromkeys((SHARED_TOKENS[provider], RENEWED_SHARED), failure) if failure else {}
                result, calls = attempt("shared", provider, model)
                leaked = [call[:2] for call in calls if call.token in issued]
                used = any(call.host == host and call.token in (SHARED_TOKENS[provider], RENEWED_SHARED) for call in calls)
                measured.add(5, f"공용 {provider} {failure or '성공'}",
                             used and not leaked and result["status"] == ("failed" if failure else "completed"),
                             f"{result['status']}, 개인 토큰 {len(leaked)}건")
    # Hermes 가 토큰을 로그나 다른 로그인 파일에 옮겨 적지 않는다. 옮기면 연결을 끊거나 갱신한 뒤에도 남는다.
    copied = sorted({str(path.relative_to(root)) for path in root.rglob("*")
                     if path.is_file() and path.name != ".env" and any(token.encode() in path.read_bytes() for token in issued)})
    measured.add(5, "개인 토큰이 profile 의 `.env` 밖에 없다", not copied, ", ".join(copied))

    # 보조 호출이 가는 쪽도 같다.
    for provider, (model, host) in SHARED.items():
        for failure in (None, "401", "429"):
            server.failing = dict.fromkeys((SHARED_TOKENS[provider], RENEWED_SHARED), failure) if failure else {}
            forget_unhealthy()
            with seen(server) as calls:
                auxiliary(home / "profiles/shared", {"provider": provider, "model": model}, "compression")
            leaked = [call[:2] for call in calls if call.token in issued]
            measured.add(5, f"공용 {provider} 의 보조 호출 {failure or '성공'}",
                         any(call.host == host for call in calls) and not leaked, f"개인 토큰 {len(leaked)}건")


if __name__ == "__main__":
    measured = Measured()
    print("| 줄 | 칸 | 결과 | 본 것 |\n| --- | --- | --- | --- |")
    with tempfile.TemporaryDirectory(prefix="grok-subscription-live-") as tmp:
        with company(Path(tmp)) as server:
            check(Path(tmp), server, measured)
    wrong = [f"{row}: {name}" for row, name, passed in measured.rows if not passed]
    assert not wrong, "틀린 칸\n" + "\n".join(wrong)
    print(f"Grok 구독 gateway 실측 통과: {len(measured.rows)}칸")
