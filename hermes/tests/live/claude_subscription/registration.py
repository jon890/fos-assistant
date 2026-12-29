"""토큰 저장과 모델 목록 조회가 겹쳐도 첫 대화가 되는지 고정 Hermes 의 실제 gateway 로 확인한다.

인자는 고정 provider 플러그인 저장소 경로와 상황마다 반복할 횟수(기본 3), 겹치는 조회 스레드 수(기본 2)다.
가짜 Claude CLI 와 합성 토큰만 쓴다. 횟수 뒤의 결과 줄에 상황마다 걸린 시간의 최대값을 낸다.
"""

import asyncio
import json
import os
from pathlib import Path
import shutil
import sys
import tempfile
import threading
import time
import uuid

import yaml

import run as live_run
from run import DECLARATION, HERMES, MODEL, PROVIDER

PLUGIN = Path("plugins/model-providers") / DECLARATION["plugin"]
SHARED = {"model": {"provider": "openrouter", "default": "fixture/public-model"}, "fallback_providers": [],
          "platform_toolsets": {"api_server": ["no_mcp"]}, "model_catalog": {"enabled": False},
          "auxiliary": {"title_generation": {"enabled": False}}}


class Queries:
    """모델 목록을 쉬지 않고 조회하는 스레드 묶음이다."""

    def __init__(self, live, name, threads):
        self.url, self.key, self.stop = f"{live[0]}/p/{name}/api/model/options", live[1], threading.Event()
        self.threads = [threading.Thread(target=self.loop) for _ in range(threads)]

    def loop(self):
        while not self.stop.is_set():
            try:
                live_run.request(self.url, self.key)
            except OSError:
                pass

    def __enter__(self):
        for thread in self.threads:
            thread.start()

    def __exit__(self, *_):
        self.stop.set()
        for thread in self.threads:
            thread.join()


class Scenario:
    def __init__(self, home, source, api, live, threads, calls):
        self.calls, self.retried, self.early_failed = calls, [], 0
        self.home, self.source, self.api, self.live, self.threads = home, source, api, live, threads
        self.took, self.saved, self.status = {}, 0.0, None

    def directory(self, name):
        return self.home / "profiles" / name

    def save(self, name, revision="r1", scenario="normal", meanwhile=None):
        """제품의 토큰 저장 경로 그대로 저장하고, 뒤에서 도는 확인까지 기다린다. (상태 코드, 답)을 준다."""
        async def call():
            started = time.monotonic()
            response = await self.api._put_and_check(name, DECLARATION, "sk-ant-oat01-" + "f" * 32, revision, asyncio.Lock())
            self.saved = max(self.saved, time.monotonic() - started)
            login = self.directory(name) / "claude-subscription-login"
            (login / "scenario").write_text(scenario)
            check = self.api.provider_loading._CHECKS[name, PROVIDER]
            if meanwhile:
                await asyncio.to_thread(meanwhile)
            await asyncio.wait([check.task])
            if not check.task.cancelled():
                check.task.result()
            self.status = check.status
            return response

        started = time.monotonic()
        response = asyncio.run(call())
        self.took[name.rstrip("0123456789")] = max(self.took.get(name.rstrip("0123456789"), 0),
                                                 time.monotonic() - started)
        left = [path.name for path in self.directory(name).glob(".fos-provider-check*")]
        assert not left, left
        return response.status_code, json.loads(response.body)

    def queries(self, name, threads=None):
        return Queries(self.live, name, threads or self.threads)

    def answer(self, name):
        result = live_run.run(self.live, name)
        assert result["status"] == "completed" and live_run.REPLY in str(result), (name, result)

    def warm(self, name):
        live_run.request(f"{self.live[0]}/p/{name}/api/model/options", self.live[1])

    def install(self, name):
        """처음 저장하는 동안 조회가 겹친다."""
        self.warm(name)
        with self.queries(name):
            assert self.save(name)[0] == 200
            self.settled(name)
        self.answer(name)

    def update(self, name):
        """잘 되던 profile 의 플러그인 버전이 바뀌는 동안 조회가 겹친다."""
        self.warm(name)
        assert self.save(name)[0] == 200
        self.answer(name)
        code = self.source / DECLARATION["plugin"] / "__init__.py"
        code.write_text(code.read_text() + f"\n# {uuid.uuid4().hex}\n")
        with self.queries(name):
            assert self.save(name) == (200, {"changed": True, "refused": False, "reason": None})
            self.settled(name)
        self.answer(name)

    def exhausted(self, name):
        """처음 읽지 못한 플러그인은 실패로 남아 다음 맞추기에 503 을 주고, 정상 사본을 받으면 등록된다."""
        code = self.source / DECLARATION["plugin"] / "__init__.py"
        original = code.read_bytes()
        loading = self.api.provider_loading
        limit, loading.TOTAL_SECONDS = loading.TOTAL_SECONDS, 0
        try:
            code.write_text('raise RuntimeError("등록 검사용 플러그인 읽기 실패")\n', encoding="utf-8")
            assert self.save(name)[0] == 200 and self.status == "FAILED", self.status
            assert self.save(name)[0] == 503 and self.status == "FAILED", self.status
        finally:
            code.write_bytes(original)
            loading.TOTAL_SECONDS = limit
        assert self.save(name)[0] == 200 and self.status == "REGISTERED", self.status
        self.answer(name)

    def lost(self, name):
        """이미 등록을 잃은 profile 의 대화는 다른 모델로 넘어가지 않고 실패하며, 다음 맞추기가 고친다. 멀쩡하면 바꾸지 않는다."""
        self.warm(name)
        assert self.save(name)[0] == 200 and self.status == "REGISTERED", self.status
        target = self.directory(name) / PLUGIN
        target.rename(self.directory(name) / "missing-provider")
        assert self.api.provider_loading.registered(self.directory(name), PROVIDER, True, threading.Event()) is False
        before = len(self.calls)
        failed = live_run.run(self.live, name)
        assert self.calls[before:] == [], self.calls[before:]
        assert live_run.failure_kind(failed)[0] == "CONNECT_FAILED", failed
        assert self.save(name)[0] == 200 and self.status == "REGISTERED", self.status
        self.answer(name)
        before = target.stat().st_ino
        assert self.save(name) == (200, {"changed": False, "refused": False, "reason": None})
        assert target.stat().st_ino == before

    def settled(self, name):
        """등록됐어야 한다. 상한 안에 못 살렸으면 실패로 남아야 하고, 다음 맞추기가 503 으로 답하며 다시 확인해 살려야 한다."""
        if self.status != "FAILED":
            assert self.status == "REGISTERED", self.status
            return
        self.retried.append(name)
        assert self.save(name)[0] == 503
        assert self.status == "REGISTERED", f"다음 맞추기에서도 {self.status}"

    def early(self, name):
        """저장 직후 확인이 끝나기 전에 보낸 대화는 Claude 가 답하거나 연결 실패로 끝난다."""
        self.warm(name)
        results = []
        with self.queries(name):
            self.save(name, meanwhile=lambda: results.append(live_run.run(self.live, name)))
            self.settled(name)
        completed = results[0]["status"] == "completed" and live_run.REPLY in str(results[0])
        assert completed or live_run.failure_kind(results[0])[0] == "CONNECT_FAILED", results
        self.early_failed += not completed
        self.answer(name)

    def running(self, name):
        """대화가 도는 동안 플러그인을 새 사본으로 바꿔도 그 대화는 끝까지 답한다."""
        self.warm(name)
        assert self.save(name, scenario="slow")[0] == 200
        results = []
        talk = threading.Thread(target=lambda: results.append(live_run.run(self.live, name)))
        talk.start()
        login = self.directory(name) / "claude-subscription-login"
        deadline = time.monotonic() + 20
        while not live_run.turns(login) and time.monotonic() < deadline:
            time.sleep(0.05)
        assert live_run.turns(login) and talk.is_alive()
        for _ in range(2):
            self.api.provider_loading.fresh_copy(self.directory(name) / PLUGIN)
            assert self.api.provider_loading.registered(self.directory(name), PROVIDER, True, threading.Event()) is True
        assert talk.is_alive(), "바꾸기 전에 대화가 끝났다"
        talk.join()
        assert results[0]["status"] == "completed" and live_run.REPLY in str(results[0]), results

    def create(self, name, answering=True):
        """gateway 가 뜬 뒤 profile 을 만들고 gateway 가 받을 때까지 기다린다."""
        make_profile(self.home, name, self.api, answering)
        directory = self.directory(name)
        # gateway 가 뜰 때 다른 profile 에 쓴 것과 같은 임시 인증 값이다.
        profile_env = {"API_SERVER_KEY": self.live[1]}
        with (directory / ".env").open("a") as env:
            env.writelines(f"{variable}={value}\n" for variable, value in profile_env.items())
        self.accept(name)

    def accept(self, name):
        """gateway 가 이 profile 의 plugin 을 다시 읽을 때까지 제품처럼 다시 묻는다."""
        from gateway.control_socket import reload_gateway_plugins
        deadline = time.monotonic() + 40
        while not (reload_gateway_plugins(self.home, profile_home=self.directory(name)) or {}).get("reloaded"):
            assert time.monotonic() < deadline, "gateway 가 새 profile 을 받지 않았다"
            time.sleep(1)

    def fresh(self, name):
        """gateway 가 뜬 뒤 만든 profile 도 토큰을 저장한 뒤 첫 대화가 된다. plugin 을 다시 읽혀도 답한다."""
        self.create(name)
        self.accept(name)
        with self.queries(name):
            assert self.save(name)[0] == 200
            self.settled(name)
        assert self.api.provider_loading.registered(self.directory(name), PROVIDER, False, threading.Event()) is True
        self.answer(name)

    def recreated(self, name):
        """지운 이름으로 profile 을 다시 만들어도 확인이 답을 받는다."""
        self.create(name)
        shutil.rmtree(self.directory(name))
        time.sleep(3)  # 살피던 스레드가 폴더가 없는 것을 보고 끝난다
        self.create(name)
        self.accept(name)
        # Hermes 가 지운 profile 을 정리하는 동안 대화 요청에 503 을 줄 수 있어 등록까지만 본다.
        assert self.save(name)[0] == 200 and self.status == "REGISTERED", self.status

    def late(self, name):
        """저장할 때 fos-ctx 가 아직 듣지 않아도(gateway 가 뜨는 중) 다시 물어 확인을 끝낸다."""
        self.create(name, answering=False)

        def listen():
            time.sleep(6)  # 받았다는 표시를 기다리는 시간보다 길다
            add_fos_ctx(self.directory(name))
            self.accept(name)

        with self.queries(name):
            assert self.save(name, meanwhile=listen)[0] == 200
            self.settled(name)
        self.answer(name)

    def overtaken(self, name):
        """같은 플러그인을 읽다 포기한 조회가 나중에 끝나도 성공한 등록을 지우지 않는다.

        두 조회가 같은 프로세스의 등록부를 쓰도록 이 프로세스에서 Hermes 와 fos-ctx 를 함께 돈다.
        """
        import providers
        from providers import plugin_reload
        from hermes_constants import reset_hermes_home_override, set_hermes_home_override
        sys.path.insert(0, str(HERMES / "plugins/fos-ctx"))
        import provider_check
        directory, load = self.directory(name), providers._import_user_module
        publish = plugin_reload.import_into_layer
        reading, timed_out, release = threading.Event(), threading.Event(), threading.Event()
        seen = []

        def ordered_load(*args, **kwargs):
            if not reading.is_set():
                reading.set()
                assert timed_out.wait(25), "같은 플러그인을 읽던 조회가 대기를 끝내지 않았다"
            return load(*args, **kwargs)

        def ordered_publish(*args, **kwargs):
            result = publish(*args, **kwargs)
            if threading.current_thread().name == "old-query":
                timed_out.set()
                release.wait(30)
            return result

        def old_query():
            token = set_hermes_home_override(str(directory))
            try:
                if reading.wait(25):
                    providers.refresh_bound_home()
            finally:
                reset_hermes_home_override(token)

        def late_result():
            old = threading.Thread(target=old_query, name="old-query")
            old.start()
            try:
                assert timed_out.wait(25), "겹친 조회가 먼저 읽은 스레드를 기다리지 않았다"
                end = time.monotonic() + 15
                while time.monotonic() < end:
                    registered = provider_check._registration(directory, PROVIDER)
                    if registered is not None:
                        seen.append(registered)
                        break
                    time.sleep(0.1)
                assert seen, "플러그인을 읽은 스레드가 등록하지 못했다"
            finally:
                release.set()
                old.join(30)
            assert not old.is_alive(), "겹친 조회가 끝나지 않았다"
            assert provider_check._registration(directory, PROVIDER) is seen[0], "늦게 끝난 조회가 등록을 바꿨다"

        original, provider_check._is_gateway = provider_check._is_gateway, lambda: True
        watcher = provider_check.Watcher(directory)
        providers.list_providers()
        providers._import_user_module = ordered_load
        plugin_reload.import_into_layer = ordered_publish
        watcher.start()
        try:
            assert self.save(name, meanwhile=late_result)[0] == 200
            assert self.status == "REGISTERED", self.status
            assert provider_check._registration(directory, PROVIDER) is seen[0]
        finally:
            providers._import_user_module, provider_check._is_gateway = load, original
            plugin_reload.import_into_layer = publish
            watcher.stop()

    def deleted(self, name):
        """확인하는 동안 토큰을 지우는 요청이 오면 남은 확인을 바로 끝내고 플러그인을 되살리지 않는다."""
        self.warm(name)
        loading = self.api.provider_loading

        async def call():
            lock = asyncio.Lock()
            await self.api._put_and_check(name, DECLARATION, "sk-ant-oat01-" + "f" * 32, "r1", lock)
            task = loading._CHECKS[name, PROVIDER].task
            await asyncio.sleep(6)  # 등록된 것을 본 뒤 다시 볼 때를 기다리는 동안이다
            assert not task.done(), "지우기 전에 확인이 끝났다"
            started = time.monotonic()
            answer = await self.api._delete_and_stop(name, DECLARATION["id"], DECLARATION, lock)
            await asyncio.wait([task], timeout=30)
            assert task.cancelled() and time.monotonic() - started < 5, "지운 뒤에도 확인이 돌았다"
            return answer

        assert json.loads(asyncio.run(call()).body)["changed"]
        assert (name, PROVIDER) not in loading._CHECKS and not (self.directory(name) / PLUGIN).exists()

    def silent(self, name):
        """fos-ctx 가 없는 profile 은 모르는 것으로 보고 저장만 한다. 플러그인을 바꾸지 않는다."""
        copied, loading = [], self.api.provider_loading
        original, limit = loading.fresh_copy, loading.TOTAL_SECONDS
        loading.fresh_copy, loading.TOTAL_SECONDS = copied.append, 5
        try:
            assert self.save(name)[0] == 200 and self.status == "UNKNOWN", self.status
        finally:
            loading.fresh_copy, loading.TOTAL_SECONDS = original, limit
        assert not copied

    def untouched(self, name):
        """토큰 없는 profile 에는 provider 도 플러그인도 생기지 않는다."""
        rows = live_run.request(f"{self.live[0]}/p/{name}/api/model/options", self.live[1])["providers"]
        assert not [row for row in rows if row["slug"] == PROVIDER and row["authenticated"]], rows
        assert not (self.directory(name) / PLUGIN).exists()
        assert live_run.run(self.live, name)["status"] == "failed"


def make_profile(home, name, api, answering=True):
    directory = home / "profiles" / name
    directory.mkdir()
    live_run.prepare_catalog_cache(directory)
    (directory / api.MANAGED_MARKER).touch()
    live_run.write_config(directory, dict(SHARED))
    if answering:
        add_fos_ctx(directory)


def add_fos_ctx(directory):
    shutil.copytree(HERMES / "plugins/fos-ctx", directory / "plugins/fos-ctx",
                    ignore=shutil.ignore_patterns("__pycache__"))
    config = yaml.safe_load((directory / "config.yaml").read_text())
    config.setdefault("plugins", {}).setdefault("enabled", []).append("fos-ctx")
    live_run.write_config(directory, config)


def restarted(root, home, source, api, count, threads):
    """gateway 를 다시 띄우며 조회가 겹쳐도, 저장 요청 없이 모든 profile 의 등록이 돌아오고 대화가 된다."""
    from live_dashboard import provider_restart
    loading, copied, names = api.provider_loading, [], [f"restarted{index}" for index in range(5)]
    for name in names:
        make_profile(home, name, api)
        api._put(name, DECLARATION, "sk-ant-oat01-" + "f" * 32, "r1")
        (home / "profiles" / name / "claude-subscription-login" / "scenario").write_text("normal")
    original = loading.fresh_copy

    def counted(target):
        copied.append(target.parents[2].name)
        original(target)

    loading.fresh_copy, loop = counted, asyncio.new_event_loop()
    loading._RUNNING = asyncio.Semaphore(loading.MAX_RUNNING)  # 이 루프에서 새로 쓴다
    threading.Thread(target=loop.run_forever, daemon=True).start()
    loop.call_soon_threadsafe(provider_restart.ensure_watching, asyncio.Lock())
    for index in range(count):
        copied.clear()
        loading._CHECKS.clear()
        with live_run.gateway(root) as live:
            started, queries = time.monotonic(), [Queries(live, name, threads) for name in names]
            for query in queries:
                query.__enter__()
            time.sleep(8)
            for query in queries:
                query.__exit__()
            while not all((name, PROVIDER) in loading._CHECKS and loading._CHECKS[name, PROVIDER].task.done() for name in names):
                assert time.monotonic() - started < loading.RESTART_SECONDS, "다시 뜬 뒤의 확인이 끝나지 않았다"
                time.sleep(0.2)
            states = {name: loading._CHECKS[name, PROVIDER].status for name in names}
            assert set(states.values()) == {"REGISTERED"}, states
            for name in names:
                result = live_run.run(live, name)
                assert result["status"] == "completed" and live_run.REPLY in str(result), (name, result)
            print(f"restarted {index + 1}/{count} 통과, 확인까지 {time.monotonic() - started:.1f}초, "
                  f"다시 읽힌 profile {sorted(set(copied))}", flush=True)


def main(root, source, proxy, calls, count, threads, kinds):
    home, cli = root / ".hermes", root / "claude"
    home.mkdir()
    cli.write_text(f"#!{sys.executable}\n" + Path(__file__).with_name("fake_claude.py").read_text())
    cli.chmod(0o700)
    path_value = f"{root}{os.pathsep}{os.defpath}"
    os.environ.clear()
    os.environ.update(HOME=str(root), HERMES_HOME=str(home), PATH=path_value, TMPDIR=str(root),
                      CLAUDE_SUBSCRIPTION_DIRECTSDK_COMMAND=str(cli),
                      FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT=str(source), HTTP_PROXY=proxy, HTTPS_PROXY=proxy,
                      ALL_PROXY=proxy, NO_PROXY="127.0.0.1,localhost")
    live_run.write_config(home, SHARED)
    live_run.prepare_catalog_cache(home)
    api = live_run.credentials()
    (home / "profiles").mkdir()
    if kinds == ["restarted"]:
        restarted(root, home, source, api, count, threads)
        return
    names = [(kind, f"{kind}{index}") for kind in kinds for index in range(count)]
    for kind, name in names:
        if kind not in ("fresh", "recreated", "late"):
            make_profile(home, name, api, answering=kind not in ("silent", "overtaken"))
    with live_run.gateway(root) as live:
        scenario = Scenario(home, source, api, live, threads, calls)
        passed, failures = {}, []
        for kind, name in names:
            try:
                getattr(scenario, kind)(name)
                passed[kind] = passed.get(kind, 0) + 1
            except AssertionError as error:
                failures.append(f"{name}: {str(error)[-600:]}")
        for kind in kinds:
            print(f"{kind}: {passed.get(kind, 0)}/{count} 통과, 확인까지 최대 {scenario.took.get(kind, 0):.1f}초")
        print(f"저장 응답 최대 {scenario.saved:.2f}초, 다음 맞추기에서 살아난 profile {scenario.retried}, "
              f"확인 전 대화의 연결 실패 {scenario.early_failed}번")
        logs = (root / "gateway.log").read_text()
        assert "sk-ant-oat01-" not in logs, "gateway 로그에 토큰 형식이 있다"
        assert not failures, "\n".join(failures)


if __name__ == "__main__":
    chosen = sys.argv[4].split(",") if len(sys.argv) > 4 else [
        "install", "update", "lost", "exhausted", "early", "running", "fresh", "recreated", "late", "overtaken", "deleted", "silent", "untouched"]
    with tempfile.TemporaryDirectory(prefix="provider-registration-") as tmp, live_run.external_endpoint() as (proxy, calls):
        # 버전 갱신 상황이 원본을 고치므로 사본에서 돈다.
        copied = Path(tmp) / "providers"
        copied.mkdir()
        shutil.copytree(Path(sys.argv[1]).resolve() / DECLARATION["plugin"], copied / DECLARATION["plugin"])
        main(Path(tmp), copied, proxy, calls, int(sys.argv[2]) if len(sys.argv) > 2 else 3,
             int(sys.argv[3]) if len(sys.argv) > 3 else 2, chosen)
    print("provider 등록 실측 통과")
