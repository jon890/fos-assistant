"""fos-ctx가 평가에만 순번과 종료 수를 보내는지 검사한다."""

import hashlib
import os
import sys
from types import SimpleNamespace
from unittest.mock import patch

import test_fos_ctx as base
from test_fos_ctx_run_trace import FakeControlPlane


ROOT = "fos-quality-00000000-0000-4000-8000-000000000001-00000000-0000-4000-8000-000000000002"


class ModelCallsTest(base.PluginFixture):
    def test_marked_root_native_child_and_follow_up_report_distinct_turns(self):
        server = FakeControlPlane()
        self.addCleanup(server.close)
        context = {"HERMES_SESSION_PLATFORM": "api_server", "HERMES_SESSION_CHAT_ID": ROOT}
        child = SimpleNamespace(active=False)
        modules = {
            "agent.delegation_context": SimpleNamespace(is_delegated_child_context=lambda: child.active),
            "gateway.session_context": SimpleNamespace(get_session_env=lambda name: context.get(name, "")),
        }
        with patch.dict(os.environ, {"FOS_CTX_POLICY_URL": server.policy_url}), patch.dict(sys.modules, modules):
            self.plugin.post_api_request(session_id=ROOT, turn_id="turn", api_request_id="one", response="저장하면 안 되는 글")
            self.plugin.post_api_request(session_id=ROOT, turn_id="turn", api_request_id="two")
            self.plugin.post_api_request(session_id=ROOT, turn_id="turn", api_request_id="one")
            self.plugin.on_session_end(session_id=ROOT, turn_id="turn")

            child.active = True
            context["HERMES_SESSION_ID"] = "registered-child"
            self.plugin.post_api_request(session_id="registered-child", turn_id="child-turn", api_request_id="one")
            self.plugin.on_session_end(session_id="registered-child", turn_id="child-turn")
            child.active = False
            self.plugin.post_api_request(session_id=ROOT, turn_id="later", api_request_id="one")
            self.plugin.on_session_end(session_id=ROOT, turn_id="later")

            context["HERMES_SESSION_CHAT_ID"] = "fos-00000000-0000-4000-8000-000000000003"
            self.plugin.post_api_request(session_id=context["HERMES_SESSION_CHAT_ID"], turn_id="ordinary", api_request_id="one")
            self.plugin.on_session_end(session_id=context["HERMES_SESSION_CHAT_ID"], turn_id="ordinary")

        bodies = server.bodies
        self.assertEqual([body["sequence"] for body in bodies], [1, 2, 1, 0, 1, 0, 1, 0])
        self.assertEqual(bodies[0], bodies[2])
        self.assertEqual([body["expected"] for body in bodies if body["sequence"] == 0], [2, 1, 1])
        self.assertEqual(bodies[4]["root_session_id"], ROOT)
        self.assertEqual(bodies[4]["session_id"], "registered-child")
        self.assertEqual(bodies[6]["turn_id"], hashlib.sha256(b"later").hexdigest())
        self.assertNotIn("저장하면 안 되는 글", str(bodies))
