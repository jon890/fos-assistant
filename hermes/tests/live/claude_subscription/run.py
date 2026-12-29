"""고정 Hermes에서 실행한다. 인자는 고정 provider 플러그인 저장소 경로다."""

import base64
import contextlib
import http.server
from io import BytesIO
import json
import os
from pathlib import Path
import secrets
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import time
from types import ModuleType, SimpleNamespace
import urllib.error
import urllib.request
import uuid

import yaml


HERMES = Path(__file__).resolve().parents[3]
# 제품은 모델 목록을 설치된 Claude Code 에서 읽어 선언에 더한다. 여기서는 정한 목록을 더한다.
DECLARATION = {**json.loads((HERMES / "model-providers/claude-subscription/provider.json").read_text()),
               "models": [{"id": "claude-sonnet-5-6"}, {"id": "claude-opus-5-6"}], "modelsRead": True}
PROVIDER = DECLARATION["hermesProvider"]
MODEL = "sonnet"
REPLY = "fixture reply"


class ExternalEndpoint(http.server.BaseHTTPRequestHandler):
    def reject(self):
        # 플러그인 목록 갱신은 모델 호출과 별개다. 이 요청도 밖으로 내보내지 않는다.
        if (self.command, self.path) != ("CONNECT", "hermes-agent.nousresearch.com:443"):
            self.server.calls.append((self.command, self.path))
        self.send_error(502)

    do_CONNECT = do_GET = do_POST = reject

    def log_message(self, *args):
        pass


@contextlib.contextmanager
def external_endpoint():
    with http.server.ThreadingHTTPServer(("127.0.0.1", 0), ExternalEndpoint) as server:
        server.calls = []
        thread = threading.Thread(target=server.serve_forever)
        thread.start()
        try:
            yield f"http://127.0.0.1:{server.server_port}", server.calls
        finally:
            server.shutdown()
            thread.join()


def credentials():
    package = ModuleType("live_dashboard")
    package.__path__ = [str(HERMES / "plugins/dashboard-profile-api")]
    sys.modules[package.__name__] = package
    from live_dashboard import model_provider_credentials
    return model_provider_credentials


def request(url, key, body=None):
    data = None if body is None else json.dumps(body).encode()
    with urllib.request.urlopen(urllib.request.Request(url, data=data, headers={
        "Authorization": f"Bearer {key}", "Content-Type": "application/json",
    }), timeout=15) as response:
        return json.load(response)


def observe(action, ready, process):
    deadline = time.monotonic() + 40
    while time.monotonic() < deadline:
        assert process.poll() is None, f"gateway 종료 코드 {process.returncode}"
        try:
            result = action()
        except (ConnectionError, urllib.error.URLError) as error:
            # 켜지는 도중의 gateway 는 /health 에 503 을 준다. 그 밖의 오류 상태는 기다려도 풀리지 않는다.
            if isinstance(error, urllib.error.HTTPError) and error.code != 503:
                raise
        else:
            if ready(result):
                return result
        time.sleep(0.1)
    raise AssertionError("gateway 응답 대기 시간 초과")


@contextlib.contextmanager
def gateway(root):
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        port = listener.getsockname()[1]
    # 매 실행에 새로 만드는 로컬 테스트 인증 값이다.
    profile_env = {"API_SERVER_KEY": secrets.token_hex(24)}
    key = profile_env["API_SERVER_KEY"]
    for profile in (root / ".hermes/profiles").iterdir():
        with (profile / ".env").open("a") as env_file:
            env_file.writelines(f"{name}={value}\n" for name, value in profile_env.items())
    endpoint = f"http://127.0.0.1:{port}"
    # 이미지와 같이 기본 플러그인 자동 설치를 막아 구독 실패 중 외부 요청을 빠짐없이 검사한다.
    env = dict(os.environ, HERMES_DISABLE_LAZY_INSTALLS="1", API_SERVER_ENABLED="true", API_SERVER_HOST="127.0.0.1",
               API_SERVER_PORT=str(port), GATEWAY_MULTIPLEX_PROFILES="true", **profile_env)
    log = root / "gateway.log"
    with log.open("w") as output, subprocess.Popen(
        [sys.executable, "-m", "hermes_cli.main", "gateway", "run"],
        env=env, stdout=output, stderr=subprocess.STDOUT,
    ) as process:
        try:
            observe(lambda: request(endpoint + "/health", key), bool, process)
            yield endpoint, key, process
        except BaseException:
            print(log.read_text(), file=sys.stderr)
            raise
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


def run(gateway_info, profile, image=None):
    endpoint, key, process = gateway_info
    prefix = "" if profile == "default" else f"/p/{profile}"
    url = f"{endpoint}{prefix}/v1/runs"
    message = "fixture request"
    if image:
        message = [{"role": "user", "content": [
            {"type": "text", "text": message},
            {"type": "image_url", "image_url": {"url": image}},
        ]}]
    started = request(url, key, {"input": message, "provider": PROVIDER, "model": MODEL})
    return observe(lambda: request(f"{url}/{started['run_id']}", key),
                   lambda result: result["status"] in {"completed", "failed", "cancelled"}, process)


def write_config(home, config):
    (home / "config.yaml").write_text(yaml.safe_dump(config))


def prepare_catalog_cache(home):
    # 기동 중 모델과 플러그인 목록을 최신화하는 외부 조회를 막는다.
    (home / "cache").mkdir()
    (home / "cache/plugin-catalog.json").write_text('{"entries": [], "removed": []}')
    (home / "models_dev_cache.json").write_text('{"fixture": {"id": "fixture", "models": {}}}')


def prepare_vision_credentials(home):
    (home / ".env").write_text("OPENROUTER_API_KEY=fixture-openrouter\nDEEPINFRA_API_KEY=fixture-deepinfra\n")
    # Nous vision은 env의 API key 대신 auth.json의 inference 토큰을 읽는다.
    def segment(value):
        return base64.urlsafe_b64encode(json.dumps(value).encode()).decode().rstrip("=")

    header = segment({"alg": "RS256"})
    claims = segment({"scope": "inference:invoke", "exp": int(time.time()) + 3600})
    (home / "auth.json").write_text(json.dumps({
        "version": 1, "active_provider": "nous",
        "providers": {"nous": {"access_token": f"{header}.{claims}.fixture"}},
    }))


def turns(login):
    log = login / "turns.jsonl"
    return [json.loads(line) for line in log.read_text().splitlines()] if log.exists() else []


def failure_kind(result):
    """실패한 실행의 글을 선언의 `failures` 로 나눈다. Control Plane 과 같이 첫 번째로 맞는 항목이다."""
    import re
    text = "\n".join(str(result.get(field) or "") for field in ("output", "error"))
    for failure in DECLARATION["failures"]:
        match = re.search(failure["pattern"].replace("(?<", "(?P<"), text)
        if match:
            return failure["kind"], match.groupdict().get("resetAt")
    return None, None


def delegation_inherits(directory):
    """위임 설정이 빈 profile 의 하위 에이전트는 부모 provider 와 모델을 이어받는다."""
    from agent.subagents.routes import resolve_task_routes
    config = yaml.safe_load((directory / "config.yaml").read_text()).get("delegation") or {}
    parent = SimpleNamespace(provider=PROVIDER, model=MODEL, base_url="process://" + PROVIDER, api_key="",
                             api_mode="chat_completions", request_overrides=None)
    routes, error = resolve_task_routes([{"goal": "fixture"}], config, parent)
    assert error is None and len(routes) == 1 and routes[0].error is None, (error, routes)
    assert routes[0].creds["provider"] is None and routes[0].creds["model"] is None, routes[0].creds


def shared_auxiliary_stays_shared(directory, calls):
    """토큰을 쓴 profile 에서 공용 provider 의 보조 호출이 실패해도 Anthropic 직접 호출로 넘어가지 않는다."""
    from agent.auxiliary_client import call_llm
    from hermes_constants import reset_hermes_home_override, set_hermes_home_override
    before = len(calls)
    token = set_hermes_home_override(str(directory))
    try:
        try:
            call_llm("compression", main_runtime={"provider": "openrouter", "model": "fixture/public-model"},
                     messages=[{"role": "user", "content": "fixture"}], timeout=10)
        except Exception:  # 공용 대역이 502 로 답해 실패하는 것이 기대값이다
            pass
        else:
            raise AssertionError("공용 대역이 거절했는데 보조 호출이 성공했다")
    finally:
        reset_hermes_home_override(token)
    made = calls[before:]
    # 대조: profile `.env` 의 공용 key 로 공용 대역을 실제로 불렀다. 같은 `.env` 에 사용자 토큰도 있다
    assert any("openrouter" in path for _, path in made), made
    return made


def auxiliary_client():
    from agent.auxiliary_client import _resolve_auto_route
    for task in ("title_generation", "compression"):
        client, model, routed = _resolve_auto_route({"provider": PROVIDER, "model": MODEL}, task=task)
        assert client is not None and model == MODEL and routed == PROVIDER, (task, model, routed)
        assert type(client).__module__.endswith(".directsdk"), type(client)
        client.close()


def check(root, plugin_source, proxy, calls):
    home = root / ".hermes"
    home.mkdir()
    cli = root / "claude"
    cli.write_text(f"#!{sys.executable}\n" + Path(__file__).with_name("fake_claude.py").read_text())
    cli.chmod(0o700)
    fixture_path = f"{root}{os.pathsep}{os.defpath}"
    os.environ.clear()
    os.environ.update(HOME=str(root), HERMES_HOME=str(home), PATH=fixture_path, TMPDIR=str(root),
                      FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT=str(plugin_source), HTTP_PROXY=proxy,
                      HTTPS_PROXY=proxy, ALL_PROXY=proxy, NO_PROXY="127.0.0.1,localhost")
    provider_dir = Path("plugins/model-providers") / DECLARATION["plugin"]
    shutil.copytree(plugin_source / DECLARATION["plugin"], home / provider_dir)
    cfg = {"model": {"provider": PROVIDER, "default": MODEL}, "fallback_providers": [],
           "platform_toolsets": {"api_server": ["no_mcp"]}, "model_catalog": {"enabled": False},
           "auxiliary": {"title_generation": {"enabled": False}}}
    default_login = root / "gateway-login"
    default_login.mkdir()
    (default_login / "scenario").write_text("normal")
    default_settings = {"isolate_profile_logins": True, "claude_config_dir": str(default_login)}
    write_config(home, dict(cfg, plugins={"entries": {PROVIDER: {"settings": default_settings}}}))
    prepare_catalog_cache(home)
    env = DECLARATION["credential"]["env"]
    (home / ".env").write_text(f"{env}=fixture-gateway-login\n")
    auxiliary_client()
    api = credentials()
    logins = {}
    failing = ("rate_limit", "billing_error", "authentication_failed", "model_not_found", "model_unsupported")
    for profile in ("unlinked", "removed", "reserve", "unknown", "configured-vision", "text-mode", "unsupported", "native",
                    "shared", "noplugin", *failing):
        directory = home / "profiles" / profile
        directory.mkdir(parents=True)
        prepare_catalog_cache(directory)
        (directory / api.MANAGED_MARKER).touch()
        if profile in {"configured-vision", "text-mode", "unsupported", "native", "shared"}:
            prepare_vision_credentials(directory)
        config = dict(cfg)
        if profile in {"unlinked", "removed", "shared"}:
            config["model"] = {"provider": "openrouter", "default": "fixture/public-model"}
        if profile == "configured-vision":
            config["auxiliary"] = {"vision": {"provider": "openrouter"}}
        write_config(directory, config)
        if profile == "unlinked":
            shutil.copytree(plugin_source / DECLARATION["plugin"], directory / provider_dir)
            continue
        result = api._put(profile, DECLARATION, "sk-ant-oat01-" + uuid.uuid4().hex, "fixture")
        answer = json.loads(result.body)
        if profile == "configured-vision":
            assert answer == {"changed": False, "refused": True, "reason": "IMAGE_NOT_NATIVE"}, answer
            assert not (directory / provider_dir).exists()
            assert env not in (directory / ".env").read_text()
            continue
        assert answer == {"changed": True, "refused": False, "reason": None}, answer
        if profile == "removed":
            deleted = api._delete(profile, DECLARATION["id"], DECLARATION)
            assert json.loads(deleted.body) == {"changed": True, "refused": False, "reason": None}
            assert not (directory / provider_dir).exists()
            assert env not in (directory / ".env").read_text()
            continue
        config = yaml.safe_load((directory / "config.yaml").read_text())
        settings = config["plugins"]["entries"][PROVIDER]["settings"]
        assert settings["extra_usage"] == "notify" and settings["extra_usage_reserve_percent"] == "95", settings
        if profile == "noplugin":
            # 토큰은 있고 provider 플러그인 폴더만 빠진 profile 이다. Hermes 공통 글이라 원인을 가리지 못한 연결 실패로 나뉜다.
            shutil.rmtree(directory / provider_dir)
            continue
        login = Path(settings["claude_config_dir"])
        assert login.is_relative_to(directory)
        (login / "scenario").write_text("normal" if profile == "shared" else profile)
        logins[profile] = login
        if profile == "text-mode":
            config["agent"] = {"image_input_mode": "text"}
        if profile == "unsupported":
            config["agent"] = {"image_input_mode": "native"}
            config["model"]["supports_vision"] = False
        write_config(directory, config)

    from PIL import Image
    buffer = BytesIO()
    Image.new("RGB", (8, 8), "red").save(buffer, format="PNG")
    image = "data:image/png;base64," + base64.b64encode(buffer.getvalue()).decode()
    with gateway(root) as live:
        default = run(live, "default")
        assert default["status"] == "completed" and turns(default_login), default
        count = len(turns(default_login))
        unlinked = run(live, "unlinked")
        assert unlinked["status"] == "failed" and "isolate_profile_logins" in str(unlinked), unlinked
        assert failure_kind(unlinked) == ("UNAVAILABLE", None), unlinked
        assert len(turns(default_login)) == count
        first = run(live, "reserve")
        assert first["status"] == "completed" and REPLY in str(first), first
        count = len(turns(logins["reserve"]))
        assert count == 1, first
        # notify 는 여유 비율을 적용하지 않는다. 주간 창이 96% 여도 다음 요청을 보낸다.
        again = run(live, "reserve")
        assert again["status"] == "completed" and REPLY in str(again), again
        assert len(turns(logins["reserve"])) == count + 1
        # notify 는 사용량 답을 얻지 못해도 요청을 거절하지 않는다.
        unknown = run(live, "unknown")
        assert unknown["status"] == "completed" and REPLY in str(unknown), unknown
        assert turns(logins["unknown"])
        # 한도, 결제, 인증, 모델 거절은 실패로 끝나고 다른 provider 나 Anthropic 직접 호출로 넘어가지 않는다(스펙 REQ7, REQ20).
        external_before_failures = len(calls)
        for profile, kind in zip(failing, ("QUOTA", "BILLING", "AUTH", "MODEL_REJECTED", "MODEL_REJECTED")):
            failed = run(live, profile)
            assert failed["status"] == "failed" and failure_kind(failed)[0] == kind, failed
        assert calls[external_before_failures:] == [], calls[external_before_failures:]
        missing = run(live, "noplugin")
        assert missing["status"] == "failed" and failure_kind(missing)[0] == "CONNECT_FAILED", missing
        delegation_inherits(home / "profiles/reserve")
        # 앞선 공용 기본 모델의 메타데이터 조회는 사진 실행의 외부 요청과 구분한다.
        external_before_photo = len(calls)
        for profile, expected_mode in (("text-mode", "text"), ("unsupported", "native"), ("native", "native")):
            result = api._check_image(profile, PROVIDER, MODEL)
            decision = json.loads(result.body)
            assert decision["mode"] == expected_mode, decision
            assert decision["supportsVision"] is (profile != "unsupported"), decision
            # Control Plane은 실제 응답의 두 조건이 모두 맞을 때만 사진을 보낸다.
            if decision["mode"] == "native" and decision["supportsVision"] is True:
                result = run(live, profile, image)
                assert result["status"] == "completed", result
            else:
                assert not turns(logins[profile])
        messages = turns(logins["native"])
        assert any(part.get("type") == "image" and part["source"]["data"] == image.split(",", 1)[1]
                   for message in messages for part in message["content"]), messages
        assert calls[external_before_photo:] == [], calls[external_before_photo:]
        endpoint, key, _ = live
        catalog = request(f"{endpoint}/p/removed/api/model/options", key)
        subscription_rows = [row for row in catalog["providers"] if row["slug"] == PROVIDER]
        assert not subscription_rows or all(row["authenticated"] is False for row in subscription_rows), subscription_rows
        assert not (home / "profiles/removed" / provider_dir).exists()
        # 토큰을 쓴 profile 에서 공용 provider 의 보조 호출이 실패해도 사용자 토큰으로 Anthropic 을 부르지 않는다(스펙 REQ20).
        # gateway 의 공용 실행은 Hermes 가 몇 분 동안 스스로 다시 시도해 실측 시간을 넘기므로 보조 호출만 직접 일으킨다.
        made = shared_auxiliary_stays_shared(home / "profiles/shared", calls)
        assert not [call for call in made if "anthropic.com" in call[1]], made
        assert not turns(logins["shared"])


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="claude-subscription-live-") as tmp, external_endpoint() as (proxy, calls):
        check(Path(tmp), Path(sys.argv[1]).resolve(), proxy, calls)
    print("Claude 구독 gateway 실측 통과")
