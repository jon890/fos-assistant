"""토큰을 쓴 뒤 gateway 의 provider 등록을 확인하고 잃었으면 다시 읽히는 흐름을 검사한다."""

import asyncio
import json
import os
import pathlib
import shutil
import sys
import threading
import time
from unittest import mock

import dashboard_profile_api_support as support

PROVIDER = "demo-provider"


class ProviderLoadingTest(support.ProfileApiRouteTest):
    def setUp(self):
        super().setUp()
        self.loading = sys.modules[self.plugin.__name__ + ".provider_loading"]
        self.home = self.root / "owner"
        self.pid = 1234
        self.patch(_gateway_pid=lambda: self.pid, ACCEPT_SECONDS=0.3, ANSWER_SECONDS=0.6, POLL_SECONDS=0.005,
                   RECHECK_SECONDS=())

    def patch(self, **values):
        for name, value in values.items():
            patch = mock.patch.object(self.loading, name, value)
            patch.start()
            self.addCleanup(patch.stop)

    def respond(self, *answers):
        """요청을 하나 받아 번호만 채운 답들을 차례로 쓰는 gateway 대역이다. 받은 요청을 담는 목록을 준다."""
        seen = []

        def loop():
            request, deadline = self.home / self.loading.REQUEST_FILE, time.monotonic() + 5
            while time.monotonic() < deadline:
                try:
                    seen.append((json.loads(request.read_text()), request.stat().st_mode & 0o777))
                    break
                except (OSError, ValueError):
                    time.sleep(0.002)
            for answer in answers:
                value = {"id": seen[0][0]["id"], **answer}
                staged = self.home / "staged-answer"
                staged.write_text(json.dumps(value))
                os.replace(staged, self.home / self.loading.ANSWER_FILE)
                time.sleep(0.03)

        thread = threading.Thread(target=loop)
        thread.start()
        self.addCleanup(thread.join)
        return seen

    def files(self):
        return list(self.home.glob(".fos-provider-check*"))

    def test_reads_the_answer_and_cleans_up(self):
        """받았다는 표시 뒤의 판정을 읽고 요청과 답 파일을 지운다. 요청에는 번호와 provider 이름만 있다"""
        seen = self.respond({"registered": None}, {"registered": False})
        self.assertIs(self.loading.registered(self.home, PROVIDER, True, threading.Event()), False)
        self.assertEqual(self.files(), [])
        request, mode = seen[0]
        self.assertEqual(set(request), {"id", "provider", "changed"})
        self.assertEqual(mode, 0o600)

    def test_stale_answer_is_not_read(self):
        """앞선 요청의 답은 번호가 달라 새 답으로 읽지 않는다"""
        self.respond({"id": "0" * 32, "registered": False})
        self.assertIsNone(self.loading.registered(self.home, PROVIDER, False, threading.Event()))
        self.assertEqual(self.files(), [])

    def test_unknown_when_gateway_is_off_or_silent(self):
        """gateway 가 꺼졌거나 옛 fos-ctx 라 답이 없으면 모르는 것으로 본다"""
        self.assertIsNone(self.loading.registered(self.home, PROVIDER, False, threading.Event()))
        self.assertEqual(self.files(), [])
        self.pid = None
        started = time.monotonic()
        self.assertIsNone(self.loading.registered(self.home, PROVIDER, False, threading.Event()))
        self.assertLess(time.monotonic() - started, 0.2)

    def test_stopped_question_leaves_the_files_of_the_next_one(self):
        """그만둔 물음은 바로 끝나고, 그사이 시작한 새 물음의 요청과 답 파일을 지우지 않는다"""
        self.patch(ACCEPT_SECONDS=30)
        request, answer = self.home / self.loading.REQUEST_FILE, self.home / self.loading.ANSWER_FILE
        old, results = threading.Event(), []
        thread = threading.Thread(target=lambda: results.append(self.loading.registered(self.home, PROVIDER, True, old)))
        thread.start()
        deadline = time.monotonic() + 5
        while not request.exists() and time.monotonic() < deadline:
            time.sleep(0.002)
        self.assertTrue(self.loading._ask(self.home, "new", PROVIDER, True, threading.Event()))
        answer.write_text(json.dumps({"id": "new", "registered": True}), encoding="utf-8")
        old.set()
        thread.join(5)
        self.assertEqual(results, [None])
        self.assertEqual(json.loads(request.read_text())["id"], "new")
        self.assertEqual(json.loads(answer.read_text())["id"], "new")
        self.loading._finish_asking(self.home, "new")
        self.assertEqual(self.files(), [])

    def test_question_stopped_before_it_starts_leaves_the_next_one(self):
        """시작하기 전에 그만둔 물음은 요청 파일을 쓰지 않고, 이미 시작한 새 물음의 파일도 그대로 둔다"""
        stopped = threading.Event()
        stopped.set()
        self.assertIsNone(self.loading.registered(self.home, PROVIDER, True, stopped))
        self.assertEqual(self.files(), [])
        request, answer = self.home / self.loading.REQUEST_FILE, self.home / self.loading.ANSWER_FILE
        self.assertTrue(self.loading._ask(self.home, "new", PROVIDER, True, threading.Event()))
        answer.write_text(json.dumps({"id": "new", "registered": True}), encoding="utf-8")
        self.assertIsNone(self.loading.registered(self.home, PROVIDER, True, stopped))
        self.assertEqual(json.loads(request.read_text())["id"], "new")
        self.assertEqual(json.loads(answer.read_text())["id"], "new")
        self.loading._finish_asking(self.home, "new")

    def test_answer_written_while_cleaning_up_is_not_left(self):
        """그만둔 물음은 요청 파일을 먼저 지워, 두 파일을 지우는 사이에 gateway 가 쓴 답이 남지 않는다"""
        unlink, stopped = self.loading._unlink, threading.Event()

        def unlink_then_answer(path):
            unlink(path)
            # fos-ctx 는 답을 쓰기 직전에 요청 파일이 남아 있는지 본다
            if stopped.is_set() and (self.home / self.loading.REQUEST_FILE).exists():
                (self.home / self.loading.ANSWER_FILE).write_text("{}")

        def stop_when_asked():
            deadline = time.monotonic() + 5
            while not (self.home / self.loading.REQUEST_FILE).exists() and time.monotonic() < deadline:
                time.sleep(0.002)
            stopped.set()

        thread = threading.Thread(target=stop_when_asked)
        thread.start()
        self.addCleanup(thread.join)
        self.patch(_unlink=unlink_then_answer, ACCEPT_SECONDS=5)
        self.assertIsNone(self.loading.registered(self.home, PROVIDER, True, stopped))
        self.assertEqual(self.files(), [])

    def test_stop_ends_the_waiting_thread(self):
        """토큰을 지우면 저장 뒤의 확인이든 gateway 가 다시 떠서 하는 확인이든 기다리던 스레드가 바로 끝난다"""
        self.patch(ACCEPT_SECONDS=3, _CHECKS={}, _RUNNING=asyncio.Semaphore(self.loading.MAX_RUNNING))
        started, finished, original = threading.Event(), threading.Event(), self.loading.registered

        def registered(*args):
            started.set()
            try:
                return original(*args)
            finally:
                finished.set()

        async def reload():
            return True

        async def main(restarted):
            self.loading.start("alice", self.home, PROVIDER, not restarted, reload, restarted=restarted)
            self.assertTrue(await asyncio.to_thread(started.wait, 5))
            self.loading.stop("alice", PROVIDER)
            self.assertTrue(await asyncio.to_thread(finished.wait, 1))

        self.patch(registered=registered)
        for restarted in (False, True):
            with self.subTest(restarted=restarted):
                started.clear()
                finished.clear()
                asyncio.run(main(restarted))
                self.assertEqual(self.files(), [])

    def test_saving_right_after_deleting_is_answered_the_first_time(self):
        """토큰을 지우고 바로 다시 저장하면 지운 확인이 어느 쪽이든 멈추고, 새 확인은 첫 물음에 답을 받는다"""
        self.patch(ACCEPT_SECONDS=0.5, ANSWER_SECONDS=5, _CHECKS={}, _RUNNING=asyncio.Semaphore(self.loading.MAX_RUNNING))
        request = self.home / self.loading.REQUEST_FILE
        asked, original = [], self.loading.registered

        def registered(*args):
            asked.append(args)
            return original(*args)

        async def reload():
            return True

        async def written(different=None):
            deadline = time.monotonic() + 5
            while time.monotonic() < deadline:
                try:
                    number = json.loads(request.read_text())["id"]
                    if number != different:
                        return number
                except (OSError, ValueError):
                    pass
                await asyncio.sleep(0.002)
            self.fail("요청 파일이 쓰이지 않았다")

        def answer(number, value):
            staged = self.home / "staged-answer"
            staged.write_text(json.dumps({"id": number, "registered": value}))
            os.replace(staged, self.home / self.loading.ANSWER_FILE)

        async def main(restarted):
            self.loading.start("alice", self.home, PROVIDER, not restarted, reload, restarted=restarted)
            first = await written()
            self.loading.stop("alice", PROVIDER)
            self.loading.start("alice", self.home, PROVIDER, True, reload)
            second = await written(first)
            answer(second, None)  # 받았다는 표시다. 새 물음은 이제 판정을 오래 기다린다
            await asyncio.sleep(0.7)  # 고치기 전에는 이 사이에 지운 확인의 0.5초가 끝나며 새 요청을 지웠다
            self.assertEqual(json.loads(request.read_text())["id"], second)
            answer(second, True)
            self.assertEqual(await self.finish(), "REGISTERED")

        self.patch(registered=registered)
        for restarted in (False, True):  # 지운 확인이 저장 뒤의 것일 때와 gateway 가 다시 떠서 한 것일 때다
            with self.subTest(restarted=restarted):
                asked.clear()
                asyncio.run(main(restarted))
                self.assertEqual(len(asked), 2)
                self.assertEqual(self.files(), [])

    def ensure(self, states, reload=True, changed=False):
        """(결과, 다시 읽힌 횟수, 물을 때마다 넘긴 changed)를 준다."""
        asked, states = [], list(states)

        def registered(home, provider, changed, stopped):
            asked.append(changed)
            return states.pop(0) if len(states) > 1 else states[0]

        async def reloading():
            return reload

        self.patch(registered=registered)
        return *asyncio.run(self.loading.ensure(self.home, PROVIDER, changed, reloading)), asked

    def test_healthy_or_unknown_is_left_alone(self):
        """등록돼 있거나 모르면 플러그인을 바꾸지 않는다"""
        self.assertEqual(self.ensure([True]), (True, 0, [False]))
        self.assertEqual(self.ensure([None]), (None, 0, [False]))

    def test_changed_plugin_is_asked_again_while_the_gateway_is_silent(self):
        """갓 바꿨는데 답이 없으면(gateway 가 뜨는 중) 바꾸지 않고 다시 묻고, 답이 오면 이어서 고친다"""
        self.patch(ASK_AGAIN_SECONDS=0)
        self.assertEqual(self.ensure([None, None, True], changed=True), (True, 0, [True, True, True]))
        self.assertEqual(self.ensure([None, False, True], changed=True)[:2], (True, 1))
        self.patch(TOTAL_SECONDS=0.05)
        self.assertEqual(self.ensure([None], changed=True)[:2], (None, 0), "상한이 지나면 모름으로 끝낸다")

    def test_lost_registration_is_reloaded_until_it_returns(self):
        """잃은 등록은 돌아올 때까지 다시 읽히고, 다시 읽힌 뒤에는 갓 바꾼 것으로 묻는다"""
        self.assertEqual(self.ensure([False, False, True]), (True, 2, [False, True, True]))

    def test_reload_stops_at_the_limits(self):
        """횟수나 시간 상한을 넘기면 다시 읽히기를 그만두고 실패로 답한다"""
        self.assertEqual(self.ensure([False])[:2], (False, self.loading.MAX_RELOADS))
        self.patch(TOTAL_SECONDS=0)
        self.assertEqual(self.ensure([False])[:2], (False, 0))

    def test_reload_stops_when_the_token_is_gone(self):
        """확인하는 사이 토큰을 지웠으면 플러그인을 되살리지 않는다"""
        self.assertEqual(self.ensure([False], reload=False)[:2], (None, 0))

    def background(self, scenario):
        """이벤트 루프 안에서 `scenario(시작 함수, 끝낼 이벤트, 부른 profile 목록)` 을 돌린다. 확인은 이벤트가 켜질 때까지 끝나지 않는다."""
        async def main():
            done, called = asyncio.Event(), []

            async def ensure(home, provider, changed, reload, loading=False):
                called.append((home.name, changed))
                await done.wait()
                return self.outcome, 0

            async def reload():
                return True

            self.patch(ensure=ensure, _CHECKS={}, _RUNNING=asyncio.Semaphore(self.loading.MAX_RUNNING))

            def start(name="alice", changed=False):
                return self.loading.start(name, self.root / name, PROVIDER, changed, reload)
            await scenario(start, done, called)
        asyncio.run(main())

    async def finish(self, name="alice"):
        check = self.loading._CHECKS[name, PROVIDER]
        await check.task
        return check.status

    def test_states_are_kept_apart(self):
        """확인 중, 등록됨, 모름, 실패를 구분해 남긴다. 확인이 끝나기 전에는 등록됨으로 적지 않는다"""
        for outcome, status in ((True, "REGISTERED"), (None, "UNKNOWN"), (False, "FAILED")):
            self.outcome = outcome

            async def scenario(start, done, called):
                start(changed=True)
                await asyncio.sleep(0)
                self.assertEqual(self.loading._CHECKS["alice", PROVIDER].status, "CHECKING")
                done.set()
                self.assertEqual(await self.finish(), status)

            with self.subTest(status=status):
                self.background(scenario)

    def test_one_check_per_profile(self):
        """확인 중에 맞추기가 겹쳐도 새로 쌓이지 않고, 그사이 토큰이 바뀌었으면 끝난 뒤 한 번만 더 돈다"""
        self.outcome = True

        async def scenario(start, done, called):
            for _ in range(3):
                start()
            await asyncio.sleep(0)
            self.assertEqual(called, [("alice", False)])
            start(changed=True)
            start(changed=True)
            done.set()
            await self.finish()
            self.assertEqual(called, [("alice", False), ("alice", True)])

        self.background(scenario)

    def test_checks_running_together_are_limited(self):
        """profile 이 많아도 정한 수까지만 동시에 확인한다"""
        self.outcome = True

        async def scenario(start, done, called):
            names = ["agent%d" % index for index in range(self.loading.MAX_RUNNING + 3)]
            for name in names:
                start(name)
            await asyncio.sleep(0.01)
            self.assertEqual(len(called), self.loading.MAX_RUNNING)
            done.set()
            for name in names:
                await self.finish(name)
            self.assertEqual(len(called), len(names))

        self.background(scenario)

    def test_change_while_waiting_for_a_turn_is_kept(self):
        """차례를 기다리는 확인에 저장이 겹치면 갓 바꾼 것으로 한 번 확인한다"""
        self.outcome = True

        async def scenario(start, done, called):
            for index in range(self.loading.MAX_RUNNING):
                start("agent%d" % index)
            start()
            await asyncio.sleep(0.01)
            start(changed=True)
            done.set()
            await self.finish()
            self.assertEqual([call for call in called if call[0] == "alice"], [("alice", True)])

        self.background(scenario)

    def confirm(self, states, waits, changed=True, during=None):
        """갓 바꾼 profile 의 확인을 끝까지 돌린다. (상태, 물은 횟수, 다시 읽힌 횟수)를 준다."""
        states, asked, reloads = list(states), [], []

        def registered(home, provider, changed, stopped):
            asked.append(changed)
            return states.pop(0) if len(states) > 1 else states[0]

        async def reload():
            reloads.append(1)
            return True

        async def main():
            self.loading.start("alice", self.home, PROVIDER, changed, reload)
            if during:
                await during(reload)
            return await self.finish()

        self.patch(registered=registered, RECHECK_SECONDS=waits, _CHECKS={}, _RUNNING=asyncio.Semaphore(1))
        return asyncio.run(main()), asked, len(reloads)

    def test_registration_lost_after_the_first_answer_is_recovered(self):
        """등록된 것을 본 뒤 늦게 끝난 조회가 등록을 지워도, 간격을 두고 다시 봐 되살린 뒤에 등록됨으로 적는다"""
        self.assertEqual(self.confirm([True, False, True], (0.01, 0.01)),
                         ("REGISTERED", [True, False, True, False, False], 1))

    def test_registration_lost_every_time_stops_watching(self):
        """되살릴 때마다 다시 잃어도 되살린 횟수의 합이 상한에 이르면 다시 보기를 새로 시작하지 않는다"""
        limit = self.loading.MAX_RELOADS
        states = [True] + [False, True] * (limit * 3)
        status, _, reloads = self.confirm(states, (0.001,))
        self.assertEqual((status, reloads), ("REGISTERED", limit))

    def test_stop_ends_the_check_and_allows_a_new_one(self):
        """토큰을 지우면 도는 확인과 차례를 기다리는 확인을 바로 끝내고, 다시 저장하면 새로 확인한다"""
        self.outcome = True

        async def scenario(start, done, called):
            start(changed=True)
            await asyncio.sleep(0)
            task = self.loading._CHECKS["alice", PROVIDER].task
            self.loading.stop("alice", PROVIDER)
            self.loading.stop("bob", PROVIDER)
            await asyncio.wait([task], timeout=5)
            self.assertTrue(task.cancelled())
            self.assertEqual(self.loading._CHECKS, {})
            done.set()
            self.assertTrue(start(changed=True))
            self.assertEqual(await self.finish(), "REGISTERED")

        self.background(scenario)

    def test_deleted_profile_stops_watching(self):
        """다시 볼 때를 기다리는 동안 profile 이 지워지면 더 묻지 않고, 실패로 남기지 않는다"""
        async def delete(reload):
            await asyncio.sleep(0)  # 확인이 시작된다. 첫 확인이 도는 동안에는 하나뿐인 차례를 쥐고 있다
            while self.loading._RUNNING.locked():
                await asyncio.sleep(0.001)
            shutil.rmtree(self.home)

        self.assertEqual(self.confirm([True], (0.1, 0.1), during=delete), ("UNKNOWN", [True], 0))

    def test_unchanged_registration_is_not_watched(self):
        """바뀐 것이 없고 등록돼 있으면 한 번만 묻는다"""
        self.assertEqual(self.confirm([True], (0.01, 0.01), changed=False), ("REGISTERED", [False], 0))

    def test_save_while_watching_starts_over(self):
        """다시 볼 때를 기다리는 동안 저장이 겹치면 기다리지 않고 처음부터 확인한다"""
        async def save(reload):
            await asyncio.sleep(0.1)
            self.assertEqual(self.loading._CHECKS["alice", PROVIDER].status, "CHECKING")
            self.patch(RECHECK_SECONDS=())
            self.loading.start("alice", self.home, PROVIDER, True, reload)

        started = time.monotonic()
        self.assertEqual(self.confirm([True], (30,), during=save), ("REGISTERED", [True, True], 0))
        self.assertLess(time.monotonic() - started, 5)

    def test_failure_is_told_until_it_recovers(self):
        """실패로 끝난 뒤의 맞추기에는 거짓으로 답하며 다시 확인하고, 되살아나거나 토큰이 바뀌면 참으로 답한다"""
        self.outcome = False

        async def scenario(start, done, called):
            done.set()
            self.assertTrue(start())
            self.assertEqual(await self.finish(), "FAILED")
            self.assertFalse(start())
            self.assertFalse(start(), "다시 확인하는 중에도 앞선 실패를 알린다")
            await self.finish()
            self.assertTrue(start(changed=True))
            await self.finish()
            self.outcome = True
            self.assertFalse(start())
            self.assertEqual(await self.finish(), "REGISTERED")
            self.assertTrue(start())
            await self.finish()

        self.background(scenario)

    def test_unexpected_error_is_a_failure(self):
        """확인이 예외로 끝나도 확인 중으로 남지 않고 실패로 남는다"""
        async def scenario(start, done, called):
            async def broken(*args):
                raise OSError("disk")
            self.patch(ensure=broken)
            start()
            self.assertEqual(await self.finish(), "FAILED")

        self.background(scenario)

    def test_fresh_copy_renews_folder_and_file_times(self):
        """새 사본은 내용이 같고 파일과 상위 폴더의 시각이 모두 새것이다. 임시 폴더는 남지 않는다"""
        target = self.home / "plugins/model-providers/demo"
        (target / "sub").mkdir(parents=True)
        (target / "sub/code.py").write_text("VALUE = 1\n", encoding="utf-8")
        for path in (target / "sub/code.py", target.parent):
            os.utime(path, (1, 1))
        self.loading.fresh_copy(target)
        self.assertEqual((target / "sub/code.py").read_text(encoding="utf-8"), "VALUE = 1\n")
        self.assertGreater((target / "sub/code.py").stat().st_mtime, 1)
        self.assertGreater(target.parent.stat().st_mtime, 1)
        self.assertEqual([path.name for path in target.parent.iterdir()], ["demo"])

    def test_both_plugins_use_the_same_file_names(self):
        """대시보드 plugin 과 fos-ctx 가 같은 요청 파일과 답 파일을 쓴다"""
        other = (pathlib.Path(support.ROOT) / "plugins/fos-ctx/provider_check.py").read_text(encoding="utf-8")
        for name in (self.loading.REQUEST_FILE, self.loading.ANSWER_FILE):
            self.assertIn('"%s"' % name, other)


if __name__ == "__main__":
    import unittest
    unittest.main()
