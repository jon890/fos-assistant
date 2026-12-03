"""Claude 보조 호출이 다른 provider를 고르지 않는 profile 틀의 조건이다."""

from pathlib import Path
import unittest

import yaml


class ClaudeSubscriptionTemplateTest(unittest.TestCase):
    def test_auxiliary_and_delegation_inherit_the_run_provider(self):
        template = Path(__file__).resolve().parents[1] / "profile-template/config.yaml.template"
        config = yaml.safe_load(template.read_text(encoding="utf-8"))

        self.assertEqual(config["model"]["provider"], "__PROVIDER__")
        self.assertEqual(config["fallback_providers"], [])
        self.assertNotIn("provider", config.get("delegation") or {})
        for task, settings in (config.get("auxiliary") or {}).items():
            with self.subTest(task=task):
                self.assertIsInstance(settings, dict)
                self.assertIn(settings.get("provider"), (None, "", "auto"))
                self.assertFalse(settings.get("fallback_chain"))
