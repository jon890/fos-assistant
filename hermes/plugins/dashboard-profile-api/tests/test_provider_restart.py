"""gateway 가 새로 뜨면 토큰이 있는 profile 의 provider 등록을 확인하고 되살리는 흐름을 검사한다."""

import asyncio
import logging
import os
import sys
from unittest import mock

import dashboard_profile_api_support as support

PROVIDER = "demo-provider"
DECLARATION = {"id": "demo", "hermesProvider": PROVIDER, "plugin": "demo-plugin", "credential": {"env": "DEMO_LOGIN"},
               "pluginSettings": {}, "models": [{"id": "demo-model"}]}


class ProviderRestartTest(support.ProfileApiRouteTest):
    @classmethod
    def setUpClass(cls):
        super().setUpClass()
        cls.ensure_watching = staticmethod(sys.modules[cls.plugin.__name__ + ".provider_restart"].ensure_watching)

    def setUp(self):
        super().setUp()
        modules = {name: sys.modules["%s.%s" % (self.plugin.__name__, name)]
                   for name in ("provider_loading", "provider_restart", "model_provider_credentials", "routes")}
        self.loading, self.restart, self.credentials, self.routes = modules.values()
        self.instance = (100, 1)
        self.lost, self.losses, self.asked, self.silent = set(), {}, [], set()
        self.patch(self.loading, _CHECKS={}, registered=self.registered, RECHECK_SECONDS=(0.01, 0.01),
                   RESTART_ASK_SECONDS=0.01, RESTART_SECONDS=5.0, FIRST_LOAD_SECONDS=0.02)
        self.patch(self.restart, WATCH_SECONDS=0.01, _WATCH=None, _gateway_instance=lambda: self.instance,
                   _profile_names=lambda: frozenset(path.name for path in self.root.iterdir() if path.is_dir()))
        for name in ("alice", "bob"):
            self.add_profile(name)
        (self.root / "plain").mkdir(exist_ok=True)

    def patch(self, module, **values):
        for name, value in values.items():
            patch = mock.patch.object(module, name, value)
            patch.start()
            self.addCleanup(patch.stop)

    def code(self, name):
        return self.root / name / "plugins/model-providers/demo-plugin/__init__.py"

    def add_profile(self, name):
        self.code(name).parent.mkdir(parents=True)
        self.code(name).write_text("VALUE = 1\n", encoding="utf-8")
        os.utime(self.code(name), (1, 1))
        marker = self.credentials._revision_marker(self.root / name, "demo")
        marker.write_bytes(self.credentials._marker_value(DECLARATION, "r1"))

    def registered(self, home, provider, changed, stopped):
        """gateway 대역이다. 파일이 새것으로 바뀌면 잃은 등록이 돌아오고, `losses` 에 남은 만큼 다시 잃는다."""
        self.asked.append((home.name, provider, changed))
        if home.name in self.silent:
            return None
        if home.name in self.lost and self.reloaded(home.name):
            os.utime(self.code(home.name), (1, 1))
            if self.losses.get(home.name, 0):
                self.losses[home.name] -= 1
            else:
                self.lost.discard(home.name)
        return home.name not in self.lost

    def reloaded(self, name):
        return self.code(name).stat().st_mtime > 1

    def watch(self, scenario):
        async def main():
            self.patch(self.loading, _RUNNING=asyncio.Semaphore(self.loading.MAX_RUNNING))
            self.ensure_watching(asyncio.Lock())
            try:
                await asyncio.wait_for(scenario(), 10)
            finally:
                self.restart._WATCH.cancel()
        asyncio.run(main())

    async def settled(self, *names):
        """이 profile 들의 확인이 끝날 때까지 기다려 상태를 준다."""
        for name in names:
            while (name, PROVIDER) not in self.loading._CHECKS:
                await asyncio.sleep(0.005)
            await self.loading._CHECKS[name, PROVIDER].task
        return [self.loading._CHECKS[name, PROVIDER].status for name in names]

    def test_lost_profile_returns_after_a_restart_and_healthy_one_is_untouched(self):
        """gateway 가 다시 뜬 뒤 등록을 잃은 profile 은 저장 요청 없이 되돌아오고, 정상인 profile 의 플러그인은 바뀌지 않는다"""
        async def scenario():
            self.assertEqual(await self.settled("alice", "bob"), ["REGISTERED"] * 2)
            self.loading._CHECKS.clear()
            before = self.code("bob").stat()
            self.lost.add("alice")
            self.instance = (200, 2)
            self.assertEqual(await self.settled("alice", "bob"), ["REGISTERED"] * 2)
            self.assertNotIn("alice", self.lost)
            after = self.code("bob").stat()
            self.assertEqual((after.st_ino, after.st_mtime), (before.st_ino, before.st_mtime))

        self.watch(scenario)
        self.assertFalse([call for call in self.asked if call[0] == "bob" and call[2]], "정상인 profile 에 다시 훑으라고 하지 않는다")

    def test_profile_still_loading_is_not_reloaded(self):
        """플러그인을 처음 읽는 동안 비어 보였을 뿐이면 다시 물어 등록된 것을 보고, 플러그인을 바꾸지 않는다"""
        original = self.loading.registered

        def loading(home, provider, changed, stopped):
            first = home.name not in {call[0] for call in self.asked}
            return original(home, provider, changed, stopped) and not first

        self.patch(self.loading, registered=loading)

        async def scenario():
            self.assertEqual(await self.settled("alice", "bob"), ["REGISTERED"] * 2)
            self.assertFalse(self.reloaded("alice") or self.reloaded("bob"))

        self.watch(scenario)

    def test_registration_lost_again_while_reloading_returns(self):
        """다시 읽히는 사이 또 잃어도 돌아올 때까지 되풀이한다"""
        self.lost.add("alice")
        self.losses["alice"] = 3

        async def scenario():
            self.assertEqual(await self.settled("alice"), ["REGISTERED"])
            self.assertEqual((self.lost, self.losses["alice"]), (set(), 0))

        self.watch(scenario)

    def test_registration_lost_after_the_first_answer_returns(self):
        """다시 뜬 직후 등록된 것을 봤어도, 늦게 끝난 조회가 지우면 다시 볼 때 되살린다"""
        self.patch(self.loading, RECHECK_SECONDS=(0.1, 0.1))

        async def scenario():
            while not [call for call in self.asked if call[0] == "alice"]:
                await asyncio.sleep(0.005)
            self.lost.add("alice")
            self.assertEqual(await self.settled("alice"), ["REGISTERED"])
            self.assertEqual(self.lost, set())

        self.watch(scenario)

    def test_silent_profile_is_asked_until_it_listens(self):
        """gateway 가 뜨는 중이라 답이 없으면 플러그인을 바꾸지 않고 다시 묻고, 듣기 시작하면 되살린다"""
        self.lost.add("alice")
        self.silent.add("alice")

        async def scenario():
            while self.asked.count(("alice", PROVIDER, False)) < 3:
                await asyncio.sleep(0.005)
            self.assertFalse(self.reloaded("alice"))
            self.silent.clear()
            self.assertEqual(await self.settled("alice"), ["REGISTERED"])
            self.assertEqual(self.lost, set())

        self.watch(scenario)

    def test_profile_that_never_answers_ends_as_unknown(self):
        """옛 fos-ctx 라 끝내 답이 없으면 정한 시간 뒤 모름으로 끝내고 플러그인을 바꾸지 않는다"""
        self.silent.add("alice")
        self.patch(self.loading, RESTART_SECONDS=0.05)

        async def scenario():
            self.assertEqual(await self.settled("alice"), ["UNKNOWN"])
            self.assertFalse(self.reloaded("alice"))

        self.watch(scenario)

    def test_waiting_for_silent_profiles_leaves_turns_to_others(self):
        """답 없는 profile 이 많아도 다시 묻기를 기다리는 동안 다른 profile 이 확인한다"""
        for index in range(self.loading.MAX_RUNNING + 2):
            self.add_profile("quiet%d" % index)
            self.silent.add("quiet%d" % index)
        self.patch(self.loading, RESTART_ASK_SECONDS=30.0)
        self.lost.add("bob")

        async def scenario():
            self.assertEqual(await self.settled("alice", "bob"), ["REGISTERED"] * 2)

        self.watch(scenario)

    def test_restart_during_a_check_is_checked_again(self):
        """확인하는 사이 gateway 가 또 뜨면 끝난 뒤 새 gateway 에서 한 번 더 확인한다"""
        self.patch(self.loading, RECHECK_SECONDS=(30.0,))

        async def scenario():
            while ("alice", PROVIDER, False) not in self.asked:
                await asyncio.sleep(0.005)
            await asyncio.sleep(0.05)
            self.lost.add("alice")
            self.patch(self.loading, RECHECK_SECONDS=())
            self.instance = (200, 2)
            self.assertEqual(await self.settled("alice"), ["REGISTERED"])
            self.assertEqual(self.lost, set())

        self.watch(scenario)

    def test_only_marked_profiles_are_checked_once_per_start(self):
        """토큰이 없거나 표식이 깨진 profile 은 묻지 않고, gateway 가 그대로면 다시 묻지 않으며, 꺼져 있으면 기다린다"""
        broken = self.root / "broken"
        broken.mkdir()
        self.credentials._revision_marker(broken, "demo").write_text("{", encoding="utf-8")
        self.instance = None

        async def scenario():
            await asyncio.sleep(0.1)
            self.assertEqual(self.asked, [], "꺼진 gateway 에는 묻지 않는다")
            self.instance = (100, 1)
            await self.settled("alice", "bob")
            count = len(self.asked)
            await asyncio.sleep(0.1)
            self.assertEqual(len(self.asked), count)

        self.watch(scenario)
        self.assertEqual({call[0] for call in self.asked}, {"alice", "bob"})

    def test_deleted_token_is_not_brought_back(self):
        """확인하는 사이 토큰을 지우거나 바꿨으면 플러그인을 다시 쓰지 않는다"""
        self.lost.add("alice")
        original = self.loading.registered

        def replaced(home, provider, changed, stopped):
            marker = self.credentials._revision_marker(home, "demo")
            marker.write_bytes(self.credentials._marker_value(DECLARATION, "r2"))
            return original(home, provider, changed, stopped)

        self.patch(self.loading, registered=replaced)

        async def scenario():
            self.assertEqual(await self.settled("alice"), ["UNKNOWN"])
            self.assertFalse(self.reloaded("alice"))

        self.watch(scenario)

    def test_watcher_survives_errors_and_starts_once(self):
        """gateway 를 보다 실패해도 살피기를 이어 가고 같은 실패는 한 번만 적는다. 요청마다 불려도 하나만 돈다"""
        failures = []

        def broken():
            if len(failures) < 3:
                failures.append(1)
                raise OSError("disk")
            return self.instance

        self.patch(self.restart, _gateway_instance=broken)

        async def scenario():
            first = self.restart._WATCH
            self.ensure_watching(asyncio.Lock())
            self.assertIs(self.restart._WATCH, first)
            self.assertEqual(await self.settled("alice"), ["REGISTERED"])

        logging.disable(logging.NOTSET)  # 공용 준비가 꺼 둔 로그를 이 검사에서만 켠다
        self.addCleanup(logging.disable, logging.CRITICAL)
        with self.assertLogs(self.restart.logger, "WARNING") as logs:
            self.watch(scenario)
        self.assertEqual(len([line for line in logs.output if "다시 떴는지" in line]), 1)

    def test_unreadable_profile_list_is_read_again(self):
        """gateway 가 뜬 직후 profile 목록을 읽지 못해도 다음에 다시 읽어 확인한다"""
        names, failures = self.restart._profile_names, []

        def unreadable():
            if len(failures) < 2:
                failures.append(1)
                return None
            return names()

        self.patch(self.restart, _profile_names=unreadable)
        self.lost.add("alice")

        async def scenario():
            self.assertEqual(await self.settled("alice", "bob"), ["REGISTERED"] * 2)
            self.assertEqual(self.lost, set())

        self.watch(scenario)

    def test_restart_while_waiting_gets_its_own_time(self):
        """답을 기다리는 동안 gateway 가 또 뜨면 새 gateway 를 기다리는 시간을 처음부터 다시 센다"""
        now = [0.0]
        self.patch(self.loading, time=mock.Mock(monotonic=lambda: now[0]))
        self.silent.add("alice")
        self.lost.add("alice")

        async def asked_more():
            count = len(self.asked)
            while len([call for call in self.asked[count:] if call[0] == "alice"]) < 3:
                await asyncio.sleep(0.005)

        async def scenario():
            while ("alice", PROVIDER, False) not in self.asked:
                await asyncio.sleep(0.005)
            check = self.loading._CHECKS["alice", PROVIDER]
            first = check.reload
            now[0] = self.loading.RESTART_SECONDS - 1
            self.instance = (200, 2)
            while check.reload is first:
                await asyncio.sleep(0.005)
            now[0] = self.loading.RESTART_SECONDS + 1
            await asked_more()
            self.silent.clear()
            self.assertEqual(await self.settled("alice"), ["REGISTERED"])
            self.assertEqual(self.lost, set())

        self.watch(scenario)

    def test_gateway_process_does_not_watch(self):
        """gateway 프로세스가 읽은 plugin 은 살피지 않고, 요청이 또 와도 다시 시작하지 않는다"""
        self.instance = (os.getpid(), 1)

        async def scenario():
            await self.restart._WATCH
            ended = self.restart._WATCH
            self.ensure_watching(asyncio.Lock())
            self.assertIs(self.restart._WATCH, ended)

        self.watch(scenario)
        self.assertEqual(self.asked, [])

    def test_first_request_starts_watching(self):
        """대시보드가 받은 첫 요청이 살피기를 시작한다. 토큰 없는 생존 확인 요청도 된다"""
        started = []
        self.patch(self.routes, ensure_watching=started.append)
        self.request("/", "GET", token=None, cookie=True)
        self.assertEqual(started, [self.routes.PROFILE_WRITE_LOCK])


if __name__ == "__main__":
    import unittest
    unittest.main()
