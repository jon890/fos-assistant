"""dashboard-profile-api 의 개인 구독 토큰 쓰기와 지우기(`PUT`, `DELETE /api/model-provider-credentials`)를 검사한다.

사진 판정 함수는 Hermes 의 `agent.image_routing` 을 흉내 낸 대역이다. 실제 함수의 시그니처는 Hermes 계약 검사가 본다.
대역은 실제처럼 `agent.image_input_mode`, 명시한 `auxiliary.vision`, 모델별 `supports_vision` 차례로 본다.
"""

import json
import os
import pathlib
import sys
import types
from unittest import mock

import yaml

import dashboard_profile_api_support as support

PATH = "/api/model-provider-credentials"
REPO_DECLARATION = (pathlib.Path(__file__).resolve().parents[1]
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
        body = {"profile": profile, "provider": self.provider, "model": self.declaration["models"][0]["id"]}
        return self.request(PATH + "/image-check", "POST", token=token, body=body, full_response=True)

    def profile_config(self):
        return yaml.safe_load((self.home / "config.yaml").read_text(encoding="utf-8"))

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
        self.assertEqual(settings["extra_usage"], "stop")
        self.assertEqual(settings["extra_usage_reserve_percent"], "95")
        login = pathlib.Path(settings["claude_config_dir"])
        self.assertEqual(login.parent, self.home)
        self.assertTrue(login.is_dir())
        models = self.profile_config()["providers"][self.provider]["models"]
        self.assertEqual({name for name, value in models.items() if value == {"supports_vision": True}},
                         {model["id"] for model in self.declaration["models"]})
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

    def legacy_profile(self, name="legacy"):
        """관리 표식 전에 만든 profile 처럼 운영자가 둔 플러그인 표식만 있는 profile 을 만들고 그쪽을 본다."""
        self.make_profile(name)
        legacy = self.root / name
        (legacy / self.plugin.CONNECTOR_HOST_MARKER).write_text("", encoding="utf-8")
        (legacy / ".env").write_text("OTHER_SETTING=kept\n", encoding="utf-8")
        self.home = legacy
        return legacy

    def credentials_module(self):
        return sys.modules[self.plugin.__name__ + ".model_provider_credentials"]

    def test_writes_and_deletes_on_profile_with_only_the_connector_host_marker(self):
        legacy = self.legacy_profile()

        written = self.put(profile="legacy")

        self.assertEqual(written.status_code, 200)
        self.assertEqual(written.body, {"changed": True, "refused": False, "reason": None})
        self.assertIn("%s=%s\n" % (self.declaration["credential"]["env"], TOKEN), self.env())
        self.assertTrue(self.plugin_dir().is_dir())
        self.assertTrue(list(legacy.glob(".fos-model-provider-*")))
        self.assertFalse((legacy / self.plugin.MANAGED_MARKER).exists())
        self.assertEqual(self.put(profile="legacy").body["changed"], False)

        deleted = self.delete(profile="legacy")

        self.assertEqual(deleted.body, {"changed": True, "refused": False, "reason": None})
        self.assertEqual(self.env(), "OTHER_SETTING=kept\n")
        self.assertFalse(self.plugin_dir().exists())
        self.assertFalse(list(legacy.glob(".fos-model-provider-*")))
        self.assertNotIn("providers", self.profile_config())
        self.assertEqual(self.delete(profile="legacy").body["changed"], False)

    def test_keeps_operator_provider_data_on_connector_host_profile(self):
        env_line = "%s=operator-value\n" % self.declaration["credential"]["env"]

        def operator_env():
            (self.home / ".env").write_text("OTHER_SETTING=kept\n" + env_line, encoding="utf-8")

        def operator_plugin():
            self.plugin_dir().mkdir(parents=True)
            (self.plugin_dir() / "operator.txt").write_text("x", encoding="utf-8")

        def operator_config():
            self.set_config(plugins={"entries": {self.provider: {"settings": {"max_concurrent": 2}}}})

        for name, prepare in {"env": operator_env, "plugin": operator_plugin, "config": operator_config}.items():
            with self.subTest(name):
                legacy = self.legacy_profile("legacy-" + name)
                prepare()
                before_env = self.env()
                before_config = self.profile_config()

                refused = self.put(profile=legacy.name)
                deleted = self.delete(profile=legacy.name)

                self.assertEqual(refused.body, {"changed": False, "refused": True, "reason": "OPERATOR_OWNED"})
                self.assertEqual(deleted.body["changed"], False)
                self.assertEqual(self.env(), before_env)
                self.assertEqual(self.profile_config(), before_config)
                self.assertFalse(list(legacy.glob(".fos-model-provider-*")))
                if name == "plugin":
                    self.assertTrue((self.plugin_dir() / "operator.txt").is_file())

    def test_connector_host_profile_resumes_after_interrupted_write_and_delete(self):
        legacy = self.legacy_profile()
        module = self.credentials_module()

        with mock.patch.object(module, "_copy_plugin", side_effect=OSError("disk")):
            self.assertEqual(self.put(profile="legacy").status_code, 500)
        self.assertTrue(list(legacy.glob(".fos-model-provider-*")))
        self.assertEqual(self.put(profile="legacy").body, {"changed": True, "refused": False, "reason": None})
        self.assertIn("%s=%s\n" % (self.declaration["credential"]["env"], TOKEN), self.env())

        real_rmtree = module.shutil.rmtree
        with mock.patch.object(module.shutil, "rmtree", side_effect=OSError("busy")):
            self.assertEqual(self.delete(profile="legacy").status_code, 500)
        self.assertTrue(list(legacy.glob(".fos-model-provider-*")))
        self.assertTrue(self.plugin_dir().exists())
        self.assertIs(module.shutil.rmtree, real_rmtree)
        self.assertEqual(self.delete(profile="legacy").body["changed"], True)
        self.assertFalse(self.plugin_dir().exists())
        self.assertFalse(list(legacy.glob(".fos-model-provider-*")))
        self.assertEqual(self.env(), "OTHER_SETTING=kept\n")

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
