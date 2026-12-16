from pathlib import Path
import unittest

import yaml


class ProfileTemplateToolsetsTest(unittest.TestCase):
    def test_api_profile_defaults_to_control_plane_delegation(self):
        """새 API profile 은 내장 위임 대신 Control Plane MCP를 연다."""
        template = Path(__file__).resolve().parents[1] / "profile-template/config.yaml.template"
        toolsets = yaml.safe_load(template.read_text(encoding="utf-8"))["platform_toolsets"]["api_server"]

        self.assertNotIn("delegation", toolsets)
        self.assertNotIn("hermes-api-server", toolsets)
        self.assertIn("fos-assistant", toolsets)
