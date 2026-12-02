"""플러그인을 붙이고 뗄 때 셸 마운트와 스킬 설치가 함께 바뀌는지 확인한다."""

import hashlib
import json
import os
from unittest import mock

import dashboard_profile_api_support as support


ROOT_ENV = "CLAUDE_PLUGIN_ROOT"
AGENT_ROOT_ENV = "FOS_ASSISTANT_CONNECTOR_AGENT_ROOT"
ROOTS_ENV = "FOS_ASSISTANT_CONNECTOR_ROOTS"
KEY_FILE_ENV = "FOS_ASSISTANT_CONNECTOR_VAULT_KEY_FILE"


class ConnectorMountTest(support.ProfileApiRouteTest):
    def setUp(self):
        super().setUp()
        demo, other = self.agent_skill_fixture()
        self.bundle = self.root.parent.resolve() / "connector-bundle"
        self.bundle.mkdir()
        self.demo = self.bundle / support.DEMO
        self.other = self.bundle / support.OTHER
        demo.rename(self.demo)
        other.rename(self.other)
        self.host = self.root.parent.resolve() / "docker-connectors"
        self.legacy = "/opt/legacy-plugin"
        self.mount = f"{self.host}/{support.DEMO}:{self.demo}:ro"
        entries = json.loads(os.environ[ROOTS_ENV])
        entries[support.DEMO]["root"] = str(self.demo)
        entries[support.OTHER]["root"] = str(self.other)
        env = mock.patch.dict(os.environ, {ROOTS_ENV: json.dumps(entries), AGENT_ROOT_ENV: str(self.bundle)})
        env.start()
        self.addCleanup(env.stop)
        self.set_mount_policy(str(self.host))
        self.set_shell(env={ROOT_ENV: self.legacy})

    def set_mount_policy(self, host, **changes):
        self.set_sandbox_policy(self.sandbox_policy(connector_root=host, profiles={
            "alice": {"env": {ROOT_ENV: self.legacy, "CAREER_WORKSPACE_ROOT": "/workspace/example"}},
            "owner": {},
        }, **changes))

    def terminal(self):
        return self.alice_config()["terminal"]

    def attach_demo(self, skipped=()):
        response = self.bind(owner="user-1")
        self.assertEqual(response.status_code, 200, response.body)
        self.assertEqual(response.body["skipped_skills"], list(skipped))

    def assert_mount_missing(self):
        self.assertNotIn(ROOT_ENV, self.terminal()["docker_env"])
        self.assertNotIn(self.mount, self.terminal()["docker_volumes"])
        self.assertEqual(self.terminal()["docker_env"]["CAREER_WORKSPACE_ROOT"], "/workspace/example")

    def test_binding_mounts_only_one_installation_and_persists_through_tool_save(self):
        self.set_mount_policy(str(self.host), read_only_mounts=[
            f"{self.host}/old:{self.demo}", f"{self.host}/shared:/opt/old-shared",
        ])
        self.attach_demo()
        before = self.terminal()
        self.assertIn(self.mount, before["docker_volumes"])
        self.assertIn(f"{self.host}/shared:/opt/old-shared:ro", before["docker_volumes"])
        self.assertNotIn(f"{self.host}/old:{self.demo}:ro", before["docker_volumes"])
        self.assertEqual(before["docker_env"][ROOT_ENV], str(self.demo))
        self.assertEqual(before["docker_forward_env"], [])
        self.assertEqual(before["credential_files"], [])
        self.assertTrue((self.root / "alice/skills/demo-runner/SKILL.md").is_file())
        self.save_sandbox_key(profile="owner", owner="user-2")
        other_terminal = self.saved_config()["terminal"]
        self.assertNotIn(self.mount, other_terminal["docker_volumes"])
        self.assertNotIn(ROOT_ENV, other_terminal.get("docker_env", {}))
        self.assertNotEqual(other_terminal["docker_volumes"][0], before["docker_volumes"][0])

        body = {"profile": "alice", "sandbox_owner": "user-1", "config": {
            "platform_toolsets": self.alice_config()["platform_toolsets"],
        }}
        self.assertEqual(self.request("/api/config", "PUT", token="valid", body=body), 200)
        self.assertEqual(self.terminal(), before)

        result = self.bind(owner="user-1", enabled=False)
        self.assertEqual(result.status_code, 200, result.body)
        after = self.terminal()
        self.assertNotIn(self.mount, after["docker_volumes"])
        self.assertNotEqual(after["docker_shared_container_key"], before["docker_shared_container_key"])
        self.assertEqual(after["docker_volumes"][0], before["docker_volumes"][0])
        self.assertFalse((self.root / "alice/skills/demo-runner").exists())

    def test_missing_attachment_directory_blocks_only_binding_that_needs_the_new_mount(self):
        before = self.terminal()
        key = hashlib.sha256(b"user-1").hexdigest()
        (self.attachment_root / "users" / key).rmdir()

        plain = self.bind(plugin=support.OTHER, vault="c2", owner="user-1")
        self.assertEqual(plain.status_code, 200, plain.body)
        self.assertEqual(self.terminal(), before)

        needs_mount = self.bind(owner="user-1")
        self.assertEqual(needs_mount.status_code, 409, needs_mount.body)
        self.assertEqual(needs_mount.body["code"], "sandbox_unavailable")
        self.assertFalse((self.root / "alice/skills/demo-runner").exists())
        self.assertEqual(self.terminal(), before)

    def test_detach_without_owner_leaves_terminal_as_it_was(self):
        self.attach_demo()
        before = self.terminal()
        result = self.bind(enabled=False)
        self.assertEqual(result.status_code, 200, result.body)
        self.assertEqual(self.terminal(), before)
        self.assertFalse((self.root / "alice/skills/demo-runner").exists())

    def test_old_policy_without_connector_root_still_uses_its_env(self):
        self.set_mount_policy(None)
        self.attach_demo()
        self.assertEqual(self.terminal()["docker_env"][ROOT_ENV], self.legacy)
        self.assertNotIn(self.mount, self.terminal()["docker_volumes"])

    def test_two_bindings_requiring_the_same_env_cannot_use_the_legacy_env(self):
        skill = self.other / "agent-skills/runner"
        skill.mkdir(parents=True)
        (skill / "SKILL.md").write_text("---\nname: other-runner\ndescription: 검사\n---\n내용\n", encoding="utf-8")
        manifest = self.other / "connector.json"
        declaration = json.loads(manifest.read_text(encoding="utf-8"))
        declaration["agent_skills"] = {"path": "./agent-skills", "sandbox_env": {"other-runner": [ROOT_ENV]}}
        manifest.write_text(json.dumps(declaration), encoding="utf-8")
        self.attach_demo()
        result = self.bind(plugin=support.OTHER, vault="c2", owner="user-1")
        self.assertEqual(result.status_code, 200, result.body)
        self.assertEqual(result.body["skipped_skills"], [{"name": "other-runner", "reasons": ["sandbox_env_missing"]}])
        self.assert_mount_missing()
        self.set_mount_policy(None)
        self.attach_demo([{"name": "demo-runner", "reasons": ["sandbox_env_missing"]}])
        self.assert_mount_missing()

    def test_invalid_installations_remove_the_legacy_env_and_skip_runner(self):
        linked = self.demo / "extra/linked"
        linked.parent.mkdir()
        linked.symlink_to(self.hermes_root, target_is_directory=True)
        skipped = [{"name": "demo-runner", "reasons": ["sandbox_env_missing"]}]
        self.attach_demo(skipped)
        self.assert_mount_missing()
        linked.unlink()
        key = self.demo / "test-key"
        key.touch()
        with mock.patch.dict(os.environ, {KEY_FILE_ENV: str(key)}):
            self.attach_demo(skipped)
            self.assert_mount_missing()
        # 실제 경로 이름이 같아도 중간 링크를 따라 설치본을 열지 않는다.
        alias = self.bundle.with_name("linked-bundle")
        alias.symlink_to(self.bundle, target_is_directory=True)
        with mock.patch.dict(os.environ, {AGENT_ROOT_ENV: str(alias)}):
            self.attach_demo(skipped)
            self.assert_mount_missing()
        with mock.patch.dict(os.environ, {AGENT_ROOT_ENV: ""}):
            self.attach_demo(skipped)
            self.assert_mount_missing()

    def test_policy_rejects_installation_roots_that_overlap_private_paths(self):
        for protected in (str(self.sandbox_root), str(self.attachment_root), self.attachment_agent_root, "/root"):
            with self.subTest(protected=protected):
                self.set_mount_policy(protected)
                self.assertEqual(self.request("/api/config", "PUT", token="valid", body=self.file_body()), 409)
        self.set_mount_policy(str(self.host))
        with mock.patch.dict(os.environ, {AGENT_ROOT_ENV: "/workspace/connectors"}):
            self.assertEqual(self.request("/api/config", "PUT", token="valid", body=self.file_body()), 409)
