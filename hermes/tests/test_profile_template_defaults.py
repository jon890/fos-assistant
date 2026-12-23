"""profile 틀이 Hermes 의 바뀐 기본값에 맡기지 않고 직접 적는 값이다."""

from pathlib import Path
import unittest

import yaml


TEMPLATE = Path(__file__).resolve().parents[1] / "profile-template/config.yaml.template"


class ProfileTemplateDefaultsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.config = yaml.safe_load(TEMPLATE.read_text(encoding="utf-8"))

    def test_child_agents_keep_the_step_limit(self):
        """하위 에이전트의 단계 제한을 250 으로 적는다. 없으면 v1.0.8 에서 끝나지 않는 위임이 비용을 계속 쓴다."""
        self.assertEqual(250, (self.config.get("delegation") or {}).get("max_iterations"))

    def test_plugins_are_not_updated_unattended(self):
        """plugin 자동 업데이트를 끈다. 켜지면 배포 묶음이 정하지 않은 plugin 버전이 실행에 들어온다."""
        self.assertIs(False, (self.config.get("plugins") or {}).get("auto_apply"))
        self.assertEqual(["fos-ctx"], self.config["plugins"]["enabled"])


if __name__ == "__main__":
    unittest.main()
