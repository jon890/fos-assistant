"""Claude 보조 호출이 다른 provider를 고르지 않는 profile 틀의 조건이다."""

from pathlib import Path
import unittest

import yaml


class ClaudeSubscriptionTemplateTest(unittest.TestCase):
    def test_auxiliary_and_delegation_inherit_the_run_provider(self):
        template = Path(__file__).resolve().parents[1] / "profile-template/config.yaml.template"
        config = yaml.safe_load(template.read_text(encoding="utf-8"))

        self.assertEqual(config["model"]["provider"], "fos-unselected")
        self.assertEqual(config["fallback_providers"], [])
        delegation = config.get("delegation") or {}
        self.assertNotIn("provider", delegation)
        self.assertNotIn("model", delegation)
        api_toolsets = config["platform_toolsets"]["api_server"]
        # 복합 도구 묶음도 vision_analyze 를 포함한다.
        vision_toolsets = {"vision", "vision_analyze", "safe", "hermes-api-server"}
        self.assertFalse(vision_toolsets.intersection(api_toolsets))
        for task, settings in (config.get("auxiliary") or {}).items():
            with self.subTest(task=task):
                self.assertIsInstance(settings, dict)
                self.assertIn(settings.get("provider"), (None, "", "auto"))
                self.assertFalse(settings.get("fallback_chain"))
