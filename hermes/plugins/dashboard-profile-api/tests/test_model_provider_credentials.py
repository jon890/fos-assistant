"""dashboard-profile-api 의 개인 구독 토큰 쓰기와 지우기(`PUT`, `DELETE /api/model-provider-credentials`)를 검사한다.

사진 판정 함수는 Hermes 의 `agent.image_routing` 을 흉내 낸 대역이다. 실제 함수의 시그니처는 Hermes 계약 검사가 본다.
대역은 실제처럼 `agent.image_input_mode`, 명시한 `auxiliary.vision`, 모델별 `supports_vision` 차례로 본다.
"""

import asyncio
import json
import os
import pathlib
import shutil
import sys
import threading
import types
from unittest import mock

import yaml

import dashboard_profile_api_support as support

PATH = "/api/model-provider-credentials"
REPO_DECLARATION = (pathlib.Path(__file__).resolve().parents[3]
                    / "model-providers" / "claude-subscription" / "provider.json")
TOKEN = "sk-ant-oat01-" + "SyntheticTokenForTestsOnly_abcdef"
OTHER_TOKEN = "sk-ant-oat01-" + "AnotherSyntheticTokenValue_123456"


def _supports_vision(provider, model, cfg):
    config = cfg or {}
    if isinstance(config.get("model"), dict) and "supports_vision" in config["model"]:
        return bool(config["model"]["supports_vision"])
    value = (((config.get("providers") or {}).get(provider) or {}).get("models") or {}).get(model) or {}
    return value.get("supports_vision")


def _input_mode(provider, model, cfg):
    config = cfg or {}
    mode = (config.get("agent") or {}).get("image_input_mode", "auto")
    if mode != "auto":
        return mode
    if (config.get("auxiliary") or {}).get("vision"):
        return "text"
    return "native" if _supports_vision(provider, model, cfg) is True else "text"


class ModelProviderCredentialsTest(support.ProfileApiRouteTest):
    def setUp(self):
        super().setUp()
        self.declaration = json.loads(REPO_DECLARATION.read_text(encoding="utf-8"))
        self.provider = self.declaration["hermesProvider"]
        self.listed = ("claude-haiku-5-5", "claude-sonnet-5-6")
        self.reader = support.StubModelReader(*self.listed)
        sources = mock.patch.dict(sys.modules[self.plugin.__name__ + ".model_providers"].MODEL_SOURCES,
                                  {"claude-code": self.reader})
        sources.start()
        self.addCleanup(sources.stop)
        base = pathlib.Path(self.tmp.name).resolve()
        source_root = base / "provider-plugins"
        self.source = source_root / self.declaration["plugin"]
        (self.source / "sub").mkdir(parents=True)
        (self.source / "plugin.yaml").write_text("name: %s\nkind: model-provider\n" % self.provider, encoding="utf-8")
        (self.source / "sub" / "code.py").write_text("VALUE = 1\n", encoding="utf-8")
        env = mock.patch.dict(os.environ, {"FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT": str(source_root)})
        env.start()
        self.addCleanup(env.stop)
        routing = types.ModuleType("agent.image_routing")
        routing.decide_image_input_mode = _input_mode
        routing._lookup_supports_vision = _supports_vision
        agent = types.ModuleType("agent")
        agent.image_routing = routing
        modules = mock.patch.dict(sys.modules, {"agent": agent, "agent.image_routing": routing})
        modules.start()
        self.addCleanup(modules.stop)
        self.make_profile("alice")
        (self.root / "alice" / ".fos-assistant-managed").write_text("", encoding="utf-8")
        (self.root / "alice" / ".env").write_text("OTHER_SETTING=kept\n", encoding="utf-8")
        self.home = self.root / "alice"

    def put(self, value=TOKEN, revision="r1", profile="alice", token="valid", **extra):
        body = {"profile": profile, "provider": self.declaration["id"], "value": value, "revision": revision, **extra}
        return self.request(PATH, "PUT", token=token, body=body, full_response=True)

    def delete(self, profile="alice", token="valid"):
        body = {"profile": profile, "provider": self.declaration["id"]}
        return self.request(PATH, "DELETE", token=token, body=body, full_response=True)

    def image_check(self, profile="alice", token="valid"):
        body = {"profile": profile, "provider": self.provider, "model": self.listed[0]}
        return self.request(PATH + "/image-check", "POST", token=token, body=body, full_response=True)

    def profile_config(self):
        return yaml.safe_load((self.home / "config.yaml").read_text(encoding="utf-8"))

    def listed_declaration(self):
        """요청 처리가 내부 함수에 넘기는, 모델 목록을 더한 선언이다."""
        return sys.modules[self.plugin.__name__ + ".model_providers"]._with_models(self.declaration)

    def vision_models(self):
        """사진 지원을 표시한 모델이다."""
        models = self.profile_config().get("providers", {}).get(self.provider, {}).get("models", {})
        return {name for name, value in models.items() if value.get("supports_vision") is True}

    def env(self):
        return (self.home / ".env").read_text(encoding="utf-8")

    def set_config(self, **values):
        config = self.profile_config()
        config.update(values)
        (self.home / "config.yaml").write_text(yaml.safe_dump(config), encoding="utf-8")

    def plugin_dir(self):
        return self.home / "plugins" / "model-providers" / self.declaration["plugin"]

    def test_requires_control_plane_token(self):
        self.assertEqual(self.put(token=None).status_code, 401)
        self.assertEqual(self.put(token="invalid").status_code, 401)
        self.assertEqual(self.delete(token="invalid").status_code, 401)
        self.assertNotIn(TOKEN, self.env())

    def test_rejects_unmanaged_profile_and_bad_bodies(self):
        self.make_profile("bob")
        self.assertEqual(self.put(profile="bob").status_code, 401)
        (self.root / "bob" / ".env").write_text("CLAUDE_CODE_OAUTH_TOKEN=operator\n", encoding="utf-8")
        self.assertEqual(self.delete(profile="bob").body["changed"], False)
        self.assertEqual((self.root / "bob" / ".env").read_text(encoding="utf-8"), "CLAUDE_CODE_OAUTH_TOKEN=operator\n")
        (self.root / "bob" / ".env").unlink()
        self.assertEqual(self.put(profile="default").status_code, 400)
        self.assertEqual(self.put(value="not-a-token").status_code, 400)
        self.assertEqual(self.put(value=TOKEN + "\nOTHER=1").status_code, 400)
        self.assertEqual(self.put(revision="bad revision").status_code, 400)
        self.assertEqual(self.put(extra="x").status_code, 400)
        self.assertEqual(self.put(profile="nobody").status_code, 404)
        self.assertFalse((self.root / "bob" / ".env").exists())

    def test_writes_plugin_settings_env_and_marker_once(self):
        response = self.put()

        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.body, {"changed": True, "refused": False, "reason": None})
        self.assertEqual((self.plugin_dir() / "sub" / "code.py").read_text(encoding="utf-8"), "VALUE = 1\n")
        settings = self.profile_config()["plugins"]["entries"][self.provider]["settings"]
        self.assertEqual(settings["extra_usage"], "notify")
        self.assertEqual(settings["extra_usage_reserve_percent"], "95")
        login = pathlib.Path(settings["claude_config_dir"])
        self.assertEqual(login.parent, self.home)
        self.assertTrue(login.is_dir())
        self.assertEqual(self.vision_models(), set(self.listed))
        self.assertEqual(self.profile_config()["model"]["provider"], "openai-codex")
        self.assertIn("OTHER_SETTING=kept\n", self.env())
        self.assertIn("%s=%s\n" % (self.declaration["credential"]["env"], TOKEN), self.env())
        self.assertEqual(oct((self.home / ".env").stat().st_mode & 0o777), oct(0o600))
        self.assertEqual(self.put().body["changed"], False)

    def test_new_value_or_revision_rewrites(self):
        self.put()
        self.assertTrue(self.put(revision="r2").body["changed"])
        self.assertTrue(self.put(value=OTHER_TOKEN, revision="r2").body["changed"])
        self.assertNotIn(TOKEN, self.env())
        self.assertEqual(self.env().count(self.declaration["credential"]["env"] + "="), 1)
        (self.source / "sub" / "code.py").write_text("VALUE = 2\n", encoding="utf-8")
        self.assertTrue(self.put(value=OTHER_TOKEN, revision="r2").body["changed"])
        self.assertEqual((self.plugin_dir() / "sub" / "code.py").read_text(encoding="utf-8"), "VALUE = 2\n")

    def test_same_token_and_revision_rewrites_changed_plugin_settings(self):
        self.put()
        module = sys.modules[self.plugin.__name__ + ".model_provider_credentials"]
        path = module.DECLARATION_ROOT / self.declaration["id"] / "provider.json"
        original = path.read_text(encoding="utf-8")
        try:
            declared = json.loads(original)
            declared["pluginSettings"]["extra_usage"] = "allow"
            path.write_text(json.dumps(declared), encoding="utf-8")
            response = self.put()
            self.assertTrue(response.body["changed"])
            settings = self.profile_config()["plugins"]["entries"][self.provider]["settings"]
            self.assertEqual(settings["extra_usage"], "allow")
            self.assertEqual(self.put().body["changed"], False)
        finally:
            path.write_text(original, encoding="utf-8")

    def test_refuses_profile_whose_provider_reads_the_token(self):
        self.set_config(model={"default": "claude-sonnet", "provider": self.declaration["tokenReaders"][0]})

        response = self.put()

        self.assertEqual(response.body, {"changed": False, "refused": True, "reason": "PROVIDER_READS_TOKEN"})
        self.assertNotIn(TOKEN, self.env())
        self.assertFalse(self.plugin_dir().exists())

    def test_refuses_when_images_would_not_go_natively(self):
        for values in ({"auxiliary": {"vision": {"provider": "openrouter"}}},
                       {"agent": {"image_input_mode": "text"}}):
            with self.subTest(values=values):
                self.set_config(**values)
                before = self.profile_config()

                response = self.put()

                self.assertEqual(response.body["reason"], "IMAGE_NOT_NATIVE")
                self.assertEqual(self.profile_config(), before)
                self.assertNotIn(TOKEN, self.env())
                self.set_config(auxiliary={}, agent={})

    def test_refuses_when_the_image_judgement_is_missing(self):
        with mock.patch.dict(sys.modules, {"agent.image_routing": None}):
            self.assertEqual(self.put().body["reason"], "IMAGE_NOT_NATIVE")
        self.assertNotIn(TOKEN, self.env())

    def test_image_check_uses_both_decisions_from_the_current_profile(self):
        self.assertEqual(self.image_check().body, {"mode": "text", "supportsVision": None})
        self.assertTrue(self.put().body["changed"])
        self.assertEqual(self.image_check().body, {"mode": "native", "supportsVision": True})
        self.set_config(agent={"image_input_mode": "text"})
        self.assertEqual(self.image_check().body, {"mode": "text", "supportsVision": True})
        self.set_config(agent={"image_input_mode": "native"}, model={"supports_vision": False})
        self.assertEqual(self.image_check().body, {"mode": "native", "supportsVision": False})

    def test_image_check_requires_service_auth_and_both_functions(self):
        self.assertEqual(self.image_check(token="invalid").status_code, 401)
        self.assertEqual(self.image_check(profile="missing").status_code, 404)
        with mock.patch.dict(sys.modules, {"agent.image_routing": None}):
            self.assertEqual(self.image_check().status_code, 500)

    def test_refuses_without_plugin_source(self):
        with mock.patch.dict(os.environ, {"FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT": ""}):
            self.assertEqual(self.put().status_code, 409)
        self.assertNotIn(TOKEN, self.env())

    def test_delete_removes_only_what_put_wrote(self):
        self.set_config(plugins={"entries": {self.provider: {"settings": {"max_concurrent": 2}}}})
        self.put()

        response = self.delete()

        self.assertEqual(response.body, {"changed": True, "refused": False, "reason": None})
        self.assertEqual(self.env(), "OTHER_SETTING=kept\n")
        self.assertFalse(self.plugin_dir().exists())
        self.assertFalse((self.home / "claude-subscription-login").exists())
        self.assertFalse(list(self.home.glob(".fos-model-provider-*")))
        config = self.profile_config()
        self.assertEqual(config["plugins"], {"entries": {self.provider: {"settings": {"max_concurrent": 2}}}})
        self.assertNotIn("providers", config)
        self.assertEqual(self.delete().body["changed"], False)
        self.assertEqual(self.delete(profile="nobody").body["changed"], False)

    def test_put_drops_models_that_left_the_list(self):
        """목록에서 빠진 모델의 사진 지원 표시는 다음 쓰기가 지우고, 사람이 더한 key 는 남는다"""
        self.put()
        old_id, kept_id = self.listed
        self.reader.set("claude-next-1", kept_id)
        config = self.profile_config()
        config["providers"][self.provider]["models"][old_id]["context_length"] = 1000
        self.set_config(providers=config["providers"])

        self.assertTrue(self.put().body["changed"])

        self.assertEqual(self.vision_models(), {"claude-next-1", kept_id})
        self.assertEqual(self.profile_config()["providers"][self.provider]["models"][old_id], {"context_length": 1000})
        self.assertFalse(self.put().body["changed"])

    def test_delete_drops_models_that_left_the_list(self):
        """목록의 모델이 바뀐 뒤 지워도 앞서 쓴 모델 항목이 설정에 남지 않는다"""
        self.put(models=["claude-opus-5-5"])
        self.reader.set("claude-next-1")

        self.assertTrue(self.delete().body["changed"])

        self.assertNotIn("providers", self.profile_config())

    def test_put_marks_tier_models_outside_the_list(self):
        """단계가 쓰는 모델은 목록에 없어도 사진 지원을 표시하고, 단계에서 빠지면 지운다"""
        self.assertTrue(self.put(models=["claude-opus-5-5", self.listed[0]]).body["changed"])
        self.assertEqual(self.vision_models(), {"claude-opus-5-5", *self.listed})
        self.assertFalse(self.put(models=["claude-opus-5-5", self.listed[0]]).body["changed"])

        self.assertTrue(self.put(models=[]).body["changed"])
        self.assertEqual(self.vision_models(), set(self.listed))

    def test_put_ignores_model_order(self):
        """단계 모델이나 읽은 목록의 순서만 달라지면 다시 쓰지 않고 changed 를 거짓으로 답한다"""
        self.reader.set("claude-next-1", "claude-next-2")
        self.assertTrue(self.put(models=["claude-opus-5-5", "claude-opus-4-1"]).body["changed"])

        self.assertFalse(self.put(models=["claude-opus-4-1", "claude-opus-5-5"]).body["changed"])

        self.reader.set("claude-next-2", "claude-next-1")
        self.assertFalse(self.put(models=["claude-opus-5-5", "claude-opus-4-1"]).body["changed"])

    def test_put_keeps_marks_while_the_list_is_unread(self):
        """목록을 읽지 못한 동안 쓴 토큰이 앞서 표시한 모델의 사진 지원을 지우지 않고, 다시 읽으면 빠진 모델만 지운다"""
        self.put()
        self.reader.set(read=False)

        self.assertTrue(self.put(revision="r2", models=["claude-opus-5-5"]).body["changed"])
        self.assertEqual(self.vision_models(), {"claude-opus-5-5", *self.listed})

        self.reader.set("claude-next-1")
        self.put(revision="r2")
        self.assertEqual(self.vision_models(), {"claude-next-1"})

    def test_put_rejects_bad_models(self):
        """모델 이름의 목록이 아닌 값은 거절하고 profile 에 아무것도 쓰지 않는다"""
        for value in ("claude-opus-5-5", None, [1], [""], ["a\nb"], ["a" * 201], ["a"] * 65):
            self.assertEqual(self.put(models=value).status_code, 400, value)
        self.assertNotIn(TOKEN, self.env())
        body = {"profile": "alice", "provider": self.declaration["id"], "models": []}
        self.assertEqual(self.request(PATH, "DELETE", token="valid", body=body), 400)

    def test_delete_works_after_the_declaration_is_gone(self):
        self.put()
        module = sys.modules[self.plugin.__name__ + ".model_provider_credentials"]
        empty = pathlib.Path(self.tmp.name).resolve() / "no-declarations"

        with mock.patch.object(module, "DECLARATION_ROOT", empty):
            self.assertEqual(self.put().status_code, 404)
            response = self.delete()
            self.assertEqual(self.delete(profile="bob-missing").body["changed"], False)
            other = {"profile": "alice", "provider": "never-written"}
            self.assertEqual(self.request(PATH, "DELETE", token="valid", body=other, full_response=True).body["changed"],
                             False)

        self.assertEqual(response.body["changed"], True)
        self.assertEqual(self.env(), "OTHER_SETTING=kept\n")
        self.assertFalse(self.plugin_dir().exists())
        self.assertNotIn("providers", self.profile_config())
        self.assertFalse(list(self.home.glob(".fos-model-provider-*")))

    def test_interrupted_delete_is_finished_by_the_next_one(self):
        """지우다 어느 단계에서 멈춰도 토큰을 가장 먼저 지우고, 그사이 선언이 사라졌어도 다시 지우면 쓴 것이 모두 지워진다"""
        module = sys.modules[self.plugin.__name__ + ".model_provider_credentials"]
        empty = pathlib.Path(self.tmp.name).resolve() / "no-declarations"
        steps = (("토큰 줄", module, "_atomic_private_write", True), ("설정", module, "_write_yaml", False),
                 ("플러그인 폴더", shutil, "rmtree", False))
        for step, target, name, token_left in steps:
            with self.subTest(step=step):
                self.assertEqual(self.put().status_code, 200)
                with mock.patch.object(module, "DECLARATION_ROOT", empty):
                    with mock.patch.object(target, name, side_effect=OSError("디스크 오류")):
                        self.assertEqual(self.delete().status_code, 500)
                    self.assertEqual(TOKEN in self.env(), token_left)

                    self.assertTrue(self.delete().body["changed"])

                    self.assertEqual(self.env(), "OTHER_SETTING=kept\n")
                    self.assertFalse(self.plugin_dir().exists())
                    self.assertFalse((self.home / "claude-subscription-login").exists())
                    self.assertNotIn("providers", self.profile_config())
                    self.assertFalse(list(self.home.glob(".fos-model-provider-*")))
                    self.assertFalse(self.delete().body["changed"])

    def test_same_revision_is_written_again_after_an_interrupted_delete(self):
        """지우다 멈춘 profile 에 같은 번호로 다시 저장해도 빠진 토큰과 플러그인을 모두 다시 쓴다"""
        self.put()
        rmtree = shutil.rmtree

        def fail_after_plugin(path, *args, **kwargs):
            rmtree(path, *args, **kwargs)
            raise OSError("디스크 오류")

        with mock.patch.object(shutil, "rmtree", fail_after_plugin):
            self.assertEqual(self.delete().status_code, 500)
        self.assertNotIn(TOKEN, self.env())
        self.assertFalse(self.plugin_dir().exists())

        self.assertTrue(self.put().body["changed"])

        self.assertIn(TOKEN, self.env())
        self.assertTrue(self.plugin_dir().is_dir())
        self.assertIn(self.provider, self.profile_config()["providers"])

    def gateway_answers(self, *states):
        """gateway 의 등록 확인이 차례로 이 값을 답하게 하고, 뒤에서 도는 확인이 끝난 뒤에 응답을 받게 한다.

        물은 profile 폴더와 changed 를 담는 목록을 준다.
        """
        loading = sys.modules[self.plugin.__name__ + ".provider_loading"]
        module = sys.modules[self.plugin.__name__ + ".model_provider_credentials"]
        states, asked = list(states), []
        original = module._put_and_check

        async def finished(profile, *args):
            response = await original(profile, *args)
            check = loading._CHECKS.get((profile, self.provider))
            if check is not None:
                await check.task
            return response

        for target, name, value in ((module, "_put_and_check", finished), (loading, "_CHECKS", {}),
                                    (loading, "RECHECK_SECONDS", ())):
            patch = mock.patch.object(target, name, value)
            patch.start()
            self.addCleanup(patch.stop)

        def registered(home, provider, changed, stopped):
            asked.append((home, provider, changed))
            return states.pop(0) if len(states) > 1 else states[0]

        patch = mock.patch.object(loading, "registered", registered)
        patch.start()
        self.addCleanup(patch.stop)
        return asked

    def test_lost_registration_is_reloaded_with_a_new_copy(self):
        """gateway 가 플러그인 등록을 잃었으면 토큰과 번호가 그대로여도 뒤에서 새 사본으로 바꾼다"""
        self.put()
        before = self.plugin_dir().stat().st_ino
        asked = self.gateway_answers(False, True)

        self.assertEqual(self.put().status_code, 200)

        self.assertNotEqual(self.plugin_dir().stat().st_ino, before)
        self.assertEqual(asked, [(self.home, self.provider, False), (self.home, self.provider, True)])

    def test_registered_plugin_is_not_replaced(self):
        """gateway 가 provider 를 알고 있거나 답이 없으면 플러그인 폴더를 바꾸지 않는다"""
        self.put()
        before = self.plugin_dir().stat().st_ino
        for state in (True, None):
            with self.subTest(state=state):
                self.gateway_answers(state)
                self.assertEqual(self.put().body["changed"], False)
                self.assertEqual(self.plugin_dir().stat().st_ino, before)

    def test_unrecovered_registration_is_an_error_without_the_token(self):
        """끝내 등록하지 못하면 다음 맞추기에 성공이 아니라 구분되는 503 으로 답하고, 답과 로그에 토큰이 없다"""
        self.gateway_answers(False)
        with self.assertLogs("profile_api_route_test", level="ERROR") as logs:
            import logging
            logging.disable(logging.NOTSET)
            try:
                self.assertEqual(self.put().status_code, 200)
                response = self.put()
            finally:
                logging.disable(logging.CRITICAL)
        self.assertEqual(response.status_code, 503)
        self.assertIn("PROVIDER_NOT_REGISTERED", json.dumps(response.body))
        self.assertIn("profile=alice", "\n".join(logs.output))
        self.assertNotIn(TOKEN, json.dumps(response.body) + "\n".join(logs.output))

    def test_deleted_token_is_not_revived_while_checking(self):
        """등록을 확인하는 사이 토큰을 지웠으면 지운 플러그인을 되살리지 않는다"""
        loading = sys.modules[self.plugin.__name__ + ".provider_loading"]
        module = sys.modules[self.plugin.__name__ + ".model_provider_credentials"]
        self.gateway_answers(None)

        def registered(home, provider, changed, stopped):
            module._delete("alice", self.declaration["id"], self.listed_declaration())
            return False

        with mock.patch.object(loading, "registered", registered):
            self.assertEqual(self.put().status_code, 200)
        self.assertFalse(self.plugin_dir().exists())
        self.assertNotIn(TOKEN, self.env())

    def test_delete_request_stops_the_check(self):
        """토큰을 지우는 요청은 그 profile 의 등록 확인만 끝낸다"""
        loading = sys.modules[self.plugin.__name__ + ".provider_loading"]
        self.put()
        with mock.patch.object(loading, "stop") as stop:
            self.assertTrue(self.delete().body["changed"])
        stop.assert_called_once_with("alice", self.provider)

    def test_newer_token_stops_the_older_check(self):
        """등록을 확인하는 사이 토큰 번호가 바뀌었으면 앞 번호의 확인은 플러그인을 바꾸지 않는다"""
        loading = sys.modules[self.plugin.__name__ + ".provider_loading"]
        module = sys.modules[self.plugin.__name__ + ".model_provider_credentials"]
        self.gateway_answers(None)

        def registered(home, provider, changed, stopped):
            module._apply("alice", self.listed_declaration(), OTHER_TOKEN, "r2")
            return False

        with mock.patch.object(loading, "registered", registered), \
                mock.patch.object(loading, "fresh_copy") as copied:
            self.assertEqual(self.put().status_code, 200)
        copied.assert_not_called()
        self.assertIn(OTHER_TOKEN, self.env())

    def test_delete_waits_for_the_copy_being_replaced(self):
        """플러그인을 새 사본으로 바꾸는 도중에 토큰을 지워도, 바꾸기가 끝난 뒤 지워 플러그인이 되살아나지 않는다"""
        loading = sys.modules[self.plugin.__name__ + ".provider_loading"]
        module = sys.modules[self.plugin.__name__ + ".model_provider_credentials"]
        replacing, deleted = threading.Event(), threading.Event()
        states, replace = [False, True], os.replace

        def slow_replace(source, target):
            if pathlib.Path(target) == self.plugin_dir():  # 옛 폴더는 치웠고 새 사본은 아직 없는 때다
                replacing.set()
                deleted.wait(0.3)
            return replace(source, target)

        async def scenario():
            lock = asyncio.Lock()
            await module._put_and_check("alice", self.listed_declaration(), TOKEN, "r1", lock)
            self.assertTrue(await asyncio.to_thread(replacing.wait, 5))
            async with lock:
                await asyncio.to_thread(module._delete, "alice", self.declaration["id"], self.listed_declaration())
                deleted.set()
            await loading._CHECKS["alice", self.provider].task

        self.put()
        with mock.patch.object(loading, "registered", lambda *args: states.pop(0)), \
                mock.patch.object(loading, "_CHECKS", {}), mock.patch.object(loading, "RECHECK_SECONDS", ()), \
                mock.patch.object(os, "replace", slow_replace):
            asyncio.run(scenario())
        self.assertFalse(self.plugin_dir().exists())
        self.assertNotIn(TOKEN, self.env())

    def test_delete_request_waits_for_the_copy_before_stopping_the_check(self):
        """새 사본으로 바꾸는 도중에 온 지우기 요청은 확인을 먼저 끊지 않아, 뒤늦게 끝난 바꾸기가 지운 플러그인을 되살리지 않는다"""
        loading = sys.modules[self.plugin.__name__ + ".provider_loading"]
        module = sys.modules[self.plugin.__name__ + ".model_provider_credentials"]
        replacing, deleted, replaced = threading.Event(), threading.Event(), threading.Event()
        states, replace, delete = [False, True], os.replace, module._delete

        def slow_replace(source, target):
            if pathlib.Path(target) != self.plugin_dir():
                return replace(source, target)
            replacing.set()
            deleted.wait(0.3)
            try:
                return replace(source, target)
            finally:
                replaced.set()

        def seen_delete(*args):
            try:
                return delete(*args)
            finally:
                deleted.set()

        async def scenario():
            lock = asyncio.Lock()
            await module._put_and_check("alice", self.listed_declaration(), TOKEN, "r1", lock)
            self.assertTrue(await asyncio.to_thread(replacing.wait, 5))
            await module._delete_and_stop("alice", self.declaration["id"], self.listed_declaration(), lock)
            self.assertTrue(await asyncio.to_thread(replaced.wait, 5))

        self.put()
        with mock.patch.object(loading, "registered", lambda *args: states.pop(0)), \
                mock.patch.object(loading, "_CHECKS", {}), mock.patch.object(loading, "RECHECK_SECONDS", ()), \
                mock.patch.object(module, "_delete", seen_delete), mock.patch.object(os, "replace", slow_replace):
            asyncio.run(scenario())
        self.assertFalse(self.plugin_dir().exists())
        self.assertNotIn(TOKEN, self.env())

    def test_check_started_while_deleting_is_stopped_too(self):
        """토큰을 지우는 도중에 gateway 가 다시 떠서 시작한 확인도, 지우기가 끝날 때 함께 끝난다"""
        loading = sys.modules[self.plugin.__name__ + ".provider_loading"]
        module = sys.modules[self.plugin.__name__ + ".model_provider_credentials"]
        deleting, started, delete = threading.Event(), threading.Event(), module._delete

        def slow_delete(*args):
            deleting.set()
            self.assertTrue(started.wait(5))
            return delete(*args)

        async def scenario():
            lock = asyncio.Lock()
            request = asyncio.create_task(
                module._delete_and_stop("alice", self.declaration["id"], self.listed_declaration(), lock))
            self.assertTrue(await asyncio.to_thread(deleting.wait, 5))
            loading.start("alice", self.home, self.provider, False, None, restarted=True)
            check = loading._CHECKS["alice", self.provider]
            started.set()
            await request
            await asyncio.wait([check.task], timeout=5)
            self.assertTrue(check.task.cancelled())
            self.assertEqual(loading._CHECKS, {})

        self.put()
        with mock.patch.object(loading, "registered", lambda home, provider, changed, stopped: stopped.wait(5) and None), \
                mock.patch.object(loading, "_CHECKS", {}), mock.patch.object(module, "_delete", slow_delete):
            asyncio.run(scenario())

    def test_refused_or_deleted_profile_is_not_checked(self):
        """토큰을 쓰지 않은 profile 과 지운 profile 은 gateway 에 묻지 않는다"""
        asked = self.gateway_answers(False)
        self.set_config(agent={"image_input_mode": "text"})
        self.assertEqual(self.put().body["reason"], "IMAGE_NOT_NATIVE")
        self.delete()
        self.assertEqual(asked, [])

    def test_token_never_appears_in_answers_or_logs(self):
        with self.assertLogs("profile_api_route_test", level="DEBUG") as logs:
            import logging
            logging.disable(logging.NOTSET)
            try:
                logging.getLogger("profile_api_route_test").debug("start")
                answers = [self.put().body, self.put(value="sk-ant-oat01-bad\n").body, self.delete().body]
            finally:
                logging.disable(logging.CRITICAL)
        self.assertNotIn(TOKEN, json.dumps(answers))
        self.assertNotIn(TOKEN, "\n".join(logs.output))
