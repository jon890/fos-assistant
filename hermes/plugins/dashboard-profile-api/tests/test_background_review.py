"""대화 뒤에 혼자 도는 되돌아보기 호출이 모든 profile 에서 꺼져 있는지 본다.

Hermes 가 이 값을 읽는 규칙은 `test_background_review_contract.py` 가 고정한 소스로 확인한다.
"""

import os
import sys

import yaml
from unittest.mock import Mock, patch

import dashboard_profile_api_support as support


OFF = {"background_review": {"enabled": False}}


class BackgroundReviewTest(support.ProfileApiRouteTest):
    def write(self, name, text):
        (self.root / name).mkdir(exist_ok=True)
        (self.root / name / "config.yaml").write_text(text, encoding="utf-8")

    def load(self, name):
        return yaml.safe_load((self.root / name / "config.yaml").read_text(encoding="utf-8"))

    def test_new_profiles_start_with_review_off(self):
        """새 에이전트 profile 과 판정 profile 의 틀은 되돌아보기를 끈다."""
        for template in (self.template, self.judge_template):
            with self.subTest(template=template.name):
                self.assertEqual(yaml.safe_load(template.read_text(encoding="utf-8")).get("auxiliary"), OFF)

    def test_startup_turns_review_off_for_existing_profiles(self):
        """기동하면 이미 있는 에이전트의 되돌아보기가 꺼지고, 다른 설정은 남고, 다시 돌려도 파일이 바뀌지 않는다."""
        self.write("owner", yaml.safe_dump({"model": {"default": "m"}}))
        self.write("guest", yaml.safe_dump({"auxiliary": {
            "background_review": {"enabled": True, "timeout": 120}, "vision": {"provider": "auto"}}}))
        # Hermes 는 객체가 아닌 값을 빈 설정으로 보고 켠다. 모양이 틀린 설정도 끈다.
        self.write("empty", "auxiliary:\n")
        self.write("broken", yaml.safe_dump({"auxiliary": {"background_review": False}}))
        self.write("done", yaml.safe_dump({"auxiliary": OFF}))

        self.assertEqual(self.plugin._migrate_background_review(), {"changed": 4, "kept": 1, "unreadable": 0})

        self.assertEqual(self.load("owner"), {"model": {"default": "m"}, "auxiliary": OFF})
        self.assertEqual(self.load("guest")["auxiliary"], {
            "background_review": {"enabled": False, "timeout": 120}, "vision": {"provider": "auto"}})
        self.assertEqual(self.load("empty")["auxiliary"], OFF)
        self.assertEqual(self.load("broken")["auxiliary"], OFF)

        names = ("owner", "guest", "empty", "broken", "done")
        before = {name: (self.root / name / "config.yaml").read_bytes() for name in names}
        self.assertEqual(self.plugin._migrate_background_review(), {"changed": 0, "kept": 5, "unreadable": 0})
        self.assertEqual({name: (self.root / name / "config.yaml").read_bytes() for name in names}, before)

    def test_one_unreadable_profile_does_not_stop_the_others(self):
        """설정을 읽지 못하는 profile 이 있어도 나머지 profile 은 꺼진다."""
        self.write("guest", "- 목록\n")
        self.write("owner", yaml.safe_dump({"model": {"default": "m"}}))
        self.assertEqual(self.plugin._migrate_background_review(), {"changed": 1, "kept": 0, "unreadable": 1})
        self.assertEqual(self.load("owner")["auxiliary"], OFF)
        self.assertEqual(self.load("guest"), ["목록"])

    def test_registration_runs_the_shutoff_before_opening_routes(self):
        """대시보드가 뜰 때 요청을 받기 전에 끄기가 한 번 돈다."""
        order = []
        drain = Mock(assess_secret_strength=Mock(return_value=None))
        modules = {"plugins": Mock(), "plugins.dashboard_auth": Mock(drain=drain), "plugins.dashboard_auth.drain": drain}
        with patch.dict(sys.modules, modules), \
                patch.dict(os.environ, {self.plugin.ENV_VAR: "x7Kq9mZp2Lw5Rt8Vb3Nc6Hd1Fg4Js0Ya"}), \
                patch.object(self.plugin, "_migrate_background_review", side_effect=lambda: order.append("off")), \
                patch.object(self.plugin, "_install_gate", side_effect=lambda: order.append("gate") or False):
            self.plugin.register(Mock())
        self.assertEqual(order, ["off", "gate"])

    def test_saving_tools_keeps_review_off(self):
        """에이전트의 도구를 저장해도 되돌아보기는 꺼진 채 남는다."""
        self.write("owner", yaml.safe_dump({**self.saved_config(), "auxiliary": OFF}))
        self.assertEqual(self.request("/api/config", "PUT", token="valid", body=self.toolset_body()), 200)
        self.assertEqual(self.saved_config()["auxiliary"], OFF)

    def test_settings_request_cannot_turn_review_on(self):
        """설정 저장 요청으로는 되돌아보기를 다시 켤 수 없다."""
        body = {"profile": "owner", "config": {"auxiliary": {"background_review": {"enabled": True}}}}
        self.assertEqual(self.request("/api/config", "PUT", token="valid", body=body), 400)
        self.assertNotIn("auxiliary", self.saved_config())
