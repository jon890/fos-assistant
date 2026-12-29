"""관리하는 profile 에서 Hermes 의 새 기본 기능을 명시적으로 끄는지 확인한다."""

import yaml

import dashboard_profile_api_support as support


class UpgradeDefaultsTest(support.ProfileApiRouteTest):
    def assert_features_off(self, config):
        self.assertIs(config["approvals"]["shared_chat_always"], False)
        self.assertIs(config["cron"]["proactive"], False)
        self.assertIs(config["dashboard"]["replay_coalesce_deltas"], False)

    def test_new_profiles_disable_the_new_defaults(self):
        """에이전트와 판정 profile 의 틀에서 새 기본 기능이 모두 꺼진다."""
        for template in (self.template, self.judge_template):
            with self.subTest(template=template.name):
                self.assert_features_off(yaml.safe_load(template.read_bytes()))

    def test_existing_profile_keeps_other_settings(self):
        """기존 profile 의 자동 일정 제안은 끄고, 승인 모드와 예약 작업 설정은 보존한다."""
        config = self.root / "owner/config.yaml"
        config.parent.mkdir(exist_ok=True)
        config.write_text("approvals: {mode: 'off'}\ncron: {proactive: true, max_concurrent_jobs: 2}\n")

        self.plugin._migrate_upgrade_defaults()
        saved = yaml.safe_load(config.read_bytes())
        self.assert_features_off(saved)
        self.assertEqual(saved["approvals"]["mode"], "off")
        self.assertEqual(saved["cron"]["max_concurrent_jobs"], 2)

        before = config.read_bytes()
        self.plugin._migrate_upgrade_defaults()
        self.assertEqual(config.read_bytes(), before)
