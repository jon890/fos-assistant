"""dashboard-profile-api 의 provider 선언 목록(`GET /api/model-providers`)을 검사한다."""

import copy
import json
import os
import pathlib
import sys
import tempfile
from unittest import mock

import dashboard_profile_api_support as support

REPO_DECLARATION = (pathlib.Path(__file__).resolve().parents[3]
                    / "model-providers" / "claude-subscription" / "provider.json")

GROK_DECLARATION = REPO_DECLARATION.parents[1] / "grok-subscription" / "provider.json"


class ModelProvidersRouteTest(support.ProfileApiRouteTest):
    def setUp(self):
        super().setUp()
        self.module = sys.modules[self.plugin.__name__ + ".model_providers"]
        self.declarations = pathlib.Path(self.tmp.name).resolve() / "declarations"
        self.plugin_root = pathlib.Path(self.tmp.name).resolve() / "provider-plugins"
        self.plugin_root.mkdir()
        self.declaration = json.loads(REPO_DECLARATION.read_text(encoding="utf-8"))
        self.reader = support.StubModelReader("claude-opus-5-6", "claude-sonnet-5-6")
        sources = mock.patch.dict(self.module.MODEL_SOURCES, {"claude-code": self.reader})
        sources.start()
        self.addCleanup(sources.stop)

    def write(self, folder, value):
        path = self.declarations / folder / "provider.json"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(value if isinstance(value, str) else json.dumps(value), encoding="utf-8")

    def providers(self, env=None):
        with mock.patch.object(self.module, "DECLARATION_ROOT", self.declarations), \
                mock.patch.dict(os.environ, env or {}):
            if env is None:
                os.environ.pop(self.module.PLUGIN_ROOT_ENV, None)
            response = self.request("/api/model-providers", "GET", token="valid", full_response=True)
        self.assertEqual(response.status_code, 200)
        return response.body["providers"]

    def test_requires_control_plane_token(self):
        self.assertEqual(self.request("/api/model-providers", "GET", cookie=True), 401)
        self.assertEqual(self.request("/api/model-providers", "GET", token="invalid"), 401)

    def test_bundle_carries_the_repository_declaration(self):
        with mock.patch.dict(os.environ):
            os.environ.pop(self.module.PLUGIN_ROOT_ENV, None)
            response = self.request("/api/model-providers", "GET", token="valid", full_response=True)
        ids = [value["id"] for value in response.body["providers"]]
        self.assertIn("claude-subscription", ids)

    def test_only_valid_declarations_are_listed(self):
        self.write("claude-subscription", self.declaration)
        other = copy.deepcopy(self.declaration)
        other["id"] = "other-name"
        self.write("mismatched", other)
        self.write("broken", "{not json")
        odd = copy.deepcopy(self.declaration)
        odd["id"] = "unknown-source"
        odd["modelSource"] = "somewhere"
        self.write("unknown-source", odd)
        missing = copy.deepcopy(self.declaration)
        missing["id"] = "missing-pattern"
        del missing["modelIdPattern"]
        self.write("missing-pattern", missing)

        providers = self.providers()

        self.assertEqual([value["id"] for value in providers], ["claude-subscription"])
        self.assertEqual(providers[0]["hermesProvider"], self.declaration["hermesProvider"])

    def test_lists_the_models_the_installed_claude_code_knows(self):
        """선언 파일을 고치지 않아도 설치된 Claude Code 의 목록이 바뀌면 모델 후보가 따라 바뀐다"""
        self.write("claude-subscription", self.declaration)
        first = self.providers()[0]
        self.reader.set("claude-sonnet-5-7")
        second = self.providers()[0]

        self.assertEqual([model["id"] for model in first["models"]], ["claude-opus-5-6", "claude-sonnet-5-6"])
        self.assertEqual((first["modelsRead"], first["runtimeVersion"]), (True, "2.1.357"))
        self.assertEqual([model["id"] for model in second["models"]], ["claude-sonnet-5-7"])

    def test_unread_list_keeps_the_declaration(self):
        """목록을 읽지 못해도 선언은 그대로 내서 이미 정한 단계의 실행이 막히지 않는다"""
        self.write("claude-subscription", self.declaration)
        self.reader.set(read=False)

        provider, = self.providers()

        self.assertEqual((provider["models"], provider["modelsRead"], provider["runtimeVersion"]), ([], False, None))
        self.assertEqual(provider["hermesProvider"], self.declaration["hermesProvider"])

    def test_installable_follows_the_operator_plugin_root(self):
        self.write("claude-subscription", self.declaration)
        root = {self.module.PLUGIN_ROOT_ENV: str(self.plugin_root)}

        self.assertFalse(self.providers()[0]["installable"])
        self.assertFalse(self.providers(root)[0]["installable"])
        (self.plugin_root / self.declaration["plugin"]).mkdir()
        self.assertTrue(self.providers(root)[0]["installable"])
        self.assertFalse(self.providers({self.module.PLUGIN_ROOT_ENV: "relative/path"})[0]["installable"])

    def grok(self, **changes):
        return {**json.loads(GROK_DECLARATION.read_text(encoding="utf-8")), **changes}

    def test_plugin_inside_the_declaration_folder_comes_first(self):
        """우리가 만든 플러그인은 선언 폴더 안의 원본을 쓰고, 운영이 둔 같은 이름의 원본보다 먼저다"""
        self.write("grok-subscription", self.grok(listed=True))
        root = {self.module.PLUGIN_ROOT_ENV: str(self.plugin_root)}
        (self.plugin_root / "grok-subscription").mkdir()
        operator = self.plugin_root / "grok-subscription"
        own = self.declarations / "grok-subscription" / "plugin"
        with mock.patch.object(self.module, "DECLARATION_ROOT", self.declarations), mock.patch.dict(os.environ, root):
            self.assertEqual(self.module._plugin_source(self.grok()), operator)
            own.mkdir()
            self.assertEqual(self.module._plugin_source(self.grok()), own)
        with mock.patch.dict(self.module.MODEL_SOURCES, {"hermes-xai": support.StubModelReader("grok-4.6")}):
            self.assertTrue(self.providers()[0]["installable"])

    def test_unlisted_declaration_stays_out_of_the_admin_list(self):
        """연결 화면이 나오기 전의 선언은 목록에 내지 않아 관리자가 켤 수 없다"""
        self.write("claude-subscription", self.declaration)
        self.write("grok-subscription", self.grok())

        self.assertIs(self.grok()["listed"], False)
        self.assertEqual([value["id"] for value in self.providers()], ["claude-subscription"])

    def test_card_fields_need_a_known_shape(self):
        """로그인 종류와 표식의 색, 글자, 목록 표시는 아는 값만 받는다"""
        self.assertTrue(self.module._valid_declaration(self.grok()))
        for changes in ({"listed": "no"}, {"appearance": {"color": "#1f2937", "letters": "G"}},
                        {"appearance": {"color": "slate", "letters": "<b>"}}, {"appearance": {"color": "slate"}},
                        {"appearance": {"color": ["slate"], "letters": "G"}},
                        {"credential": {**self.grok()["credential"], "login": "somewhere"}},
                        {"credential": {**self.grok()["credential"], "login": ["xai-device"]}}):
            self.assertFalse(self.module._valid_declaration(self.grok(**changes)), changes)

    def test_repository_declaration_is_valid(self):
        self.assertTrue(self.module._valid_declaration(self.declaration))
        broken = copy.deepcopy(self.declaration)
        broken["modelIdPattern"] = "("
        self.assertFalse(self.module._valid_declaration(broken))
        broken = copy.deepcopy(self.declaration)
        broken["credential"]["pattern"] = "("
        self.assertFalse(self.module._valid_declaration(broken))

    def test_failure_patterns_need_a_known_kind_and_a_compiling_pattern(self):
        for change in ({"kind": "TIMEOUT"}, {"pattern": "("}, {"notice": ""}):
            broken = copy.deepcopy(self.declaration)
            broken["failures"][0].update(change)
            self.assertFalse(self.module._valid_declaration(broken), change)

    def test_failure_patterns_classify_the_measured_gateway_text(self):
        # Control Plane 은 Java 정규식으로 읽는다. 이름 붙은 group 만 Python 표기로 옮겨 같은 글을 분류한다.
        import re

        def kind(text):
            for failure in self.declaration["failures"]:
                match = re.search(self.module.python_pattern(failure["pattern"]), text)
                if match:
                    return failure["kind"], match.groupdict().get("resetAt")
            return None

        self.assertEqual(kind("Claude plan limit reached: ... The plan limit resets at 2100-01-01T00:00:00Z. To continue"),
                         ("QUOTA", "2100-01-01T00:00:00Z"))
        # 플러그인 0.5.4 부터는 재설정 시각이 괄호 안에 온다
        self.assertEqual(kind("Claude plan limit reached (resets at 2100-01-01T00:00:00Z): ... was not sent."),
                         ("QUOTA", "2100-01-01T00:00:00Z"))
        self.assertEqual(kind("Claude Code isn't signed in where Hermes runs it. Sign in with `claude`"), ("AUTH", None))
        self.assertEqual(kind("Provider said: HTTP 529: Native API error: Overloaded"), ("OVERLOAD", None))
        self.assertEqual(kind("Billing or credits exhausted: HTTP 402: Native API error: low"), ("BILLING", None))
        # Hermes 공통 글이다. 실행 파일 없음, 플러그인 없음, 다른 로그인 문제가 모두 이 글이라 원인을 가리지 못한다
        self.assertEqual(kind("⚠️ I couldn't connect to the AI model service, so this message wasn't processed. "
                              "Use /login to sign in again"), ("CONNECT_FAILED", None))
        # 실행을 시작하는 도중 provider 등록이 사라지면 Hermes 가 구독 provider 의 설정으로 OpenAI 클라이언트를 만들다 실패한다
        self.assertEqual(kind("OpenAI.__init__() got an unexpected keyword argument 'command'"), ("CONNECT_FAILED", None))
        self.assertIsNone(kind("tool() got an unexpected keyword argument 'command'"))
        # 로그인 격리 글에도 HTTP 401 이 있다. 토큰이 아직 profile 에 쓰이지 않은 것이라 다시 쓰기로 고치는 쪽이다
        self.assertEqual(kind("Provider said: HTTP 401: ... (isolate_profile_logins) ..."), ("UNAVAILABLE", None))
        self.assertEqual(kind("Provider said: HTTP 401: Claude Code is installed but has no usable login"), ("AUTH", None))
        self.assertIsNone(kind("Native request failed: error_max_turns"))
        # 없는 모델이다. 뒤의 400 은 플러그인이 재시도를 막은 응답이라 까닭이 아니다
        self.assertEqual(kind("Provider said: HTTP 404: Incomplete upstream response (first upstream attempt: status 404, "
                              "request_id req_1, upstream said: model: claude-sonnet-9-9): API Error: 400 "
                              "HERMES_MODEL_ADMISSION_CONSUMED"), ("MODEL_REJECTED", None))
        self.assertEqual(kind("Native API error: API Error: 400 Claude Code 2.1.352 does not support this model; "
                              "update to 2.1.354"), ("MODEL_REJECTED", None))
        self.assertIsNone(kind("Provider said: HTTP 404: Incomplete upstream response (first upstream attempt: status 404, "
                               "upstream said: page not found)"))

    def test_unknown_provider_text_is_a_connect_failure_only_for_this_provider(self):
        """Claude 구독 provider 를 모른다는 Hermes 글은 연결 실패이고, 다른 provider 를 모른다는 글은 아니다."""
        import re

        def kind(text):
            return next((failure["kind"] for failure in self.declaration["failures"]
                         if re.search(self.module.python_pattern(failure["pattern"]), text)), None)

        # v0.23.6 gateway 가 플러그인이 없는 profile 의 실행에 남긴 글이다
        tail = ("Check 'hermes model' for available providers, or run 'hermes doctor' to diagnose config issues.")
        self.assertEqual("CONNECT_FAILED",
                         kind("⚠️ Unknown provider '%s'. %s" % (self.declaration["hermesProvider"], tail)))
        self.assertIsNone(kind("⚠️ Unknown provider 'openrouterx'. " + tail))
        self.assertIsNone(kind("The log says Unknown provider, but the request succeeded."))


if __name__ == "__main__":
    import unittest
    unittest.main()
