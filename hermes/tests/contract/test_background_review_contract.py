"""되돌아보기를 끄는 설정이 고정 Hermes 에서 실제로 호출을 막는지 본다(hermes/docs/contract/settings-api.md 「대화 뒤의 되돌아보기」).

`agent/background_review.py` 와 `run_agent.py` 전체는 의존이 많아, 설정을 읽는 함수와 호출을 시작하는 함수만 꺼내 그대로 돌린다.
"""
import ast
import logging
import os
import pathlib
import sys
import types
import unittest
from typing import Any, Optional
from unittest import mock

import yaml

import shared_path  # noqa: F401
import hermes_contract as contract

SOURCE_ENV = "HERMES_SOURCE"
REQUIRED_ENV = "HERMES_CONTRACT_REQUIRED"
HERMES = pathlib.Path(__file__).resolve().parents[2]


def _module(name, **values):
    module = types.ModuleType(name)
    vars(module).update(values)
    return module


@unittest.skipUnless(os.environ.get(SOURCE_ENV) or os.environ.get(REQUIRED_ENV), "HERMES_SOURCE 가 없어 실제 소스 계약 검사를 건너뛴다")
class BackgroundReviewContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if not os.environ.get(SOURCE_ENV):
            raise AssertionError("HERMES_CONTRACT_REQUIRED 인데 HERMES_SOURCE 가 없다")
        cls.root = pathlib.Path(os.environ[SOURCE_ENV])

    def functions(self, relative, namespace):
        """계약에 적은 함수만 소스에서 꺼내 올린다. 하나라도 없으면 실패한다."""
        names = contract.BACKGROUND_REVIEW[relative]
        tree = ast.parse((self.root / relative).read_bytes())
        found = [node for node in ast.walk(tree) if isinstance(node, ast.FunctionDef) and node.name in names]
        self.assertEqual(sorted(node.name for node in found), sorted(names), f"{relative} 의 함수가 바뀌었다")
        exec(compile(ast.Module(body=found, type_ignores=[]), relative, "exec"), namespace)
        return namespace

    def started(self, config, **call):
        """그 설정으로 답 뒤의 되돌아보기를 시작했을 때 실제로 모델을 부르러 간 횟수다."""
        names = {"Any": Any, "Optional": Optional, "logger": logging.getLogger("contract")}
        truthy = self.functions("utils/env.py",
                                {**names, "TRUTHY_STRINGS": frozenset({"1", "true", "yes", "on"})})["is_truthy_value"]
        review = self.functions("agent/background_review.py", dict(names))
        agent = self.functions("run_agent.py", {**names, "_review_should_defer": lambda *_: False})
        spawned = mock.Mock()
        modules = {
            "agent": _module("agent"),
            "agent.background_review": _module(
                "agent.background_review", load_background_review_settings=review["load_background_review_settings"]),
            "agent.safe_worker_policy": _module("agent.safe_worker_policy", safe_worker_enabled=lambda: False),
            "agent.turn_finalizer": _module("agent.turn_finalizer", _clone_background_review_messages=list),
            "agent.voice_turn_route": _module("agent.voice_turn_route", review_reasoning_scope=lambda _: mock.MagicMock()),
            "gateway": _module("gateway"),
            "gateway.session_finite": _module("gateway.session_finite", finite_turn_required=lambda: False),
            "hermes_cli": _module("hermes_cli"),
            "hermes_cli.config": _module("hermes_cli.config", load_config_readonly=lambda: config),
            "tools": _module("tools"),
            "tools.context": _module("tools.context", host_feature_enabled=lambda _: True),
            "utils": _module("utils", is_truthy_value=truthy),
        }
        with mock.patch.dict(sys.modules, modules):
            agent["_spawn_background_review"](types.SimpleNamespace(_spawn_background_review_now=spawned), [],
                                              review_memory=True, review_skills=True, **call)
        return spawned.call_count

    def test_profile_templates_stop_the_call(self):
        """두 profile 틀의 설정으로는 되돌아보기 호출이 시작되지 않는다."""
        for kind in ("profile-template", "judge-profile"):
            with self.subTest(kind=kind):
                config = yaml.safe_load((HERMES / kind / "config.yaml.template").read_text(encoding="utf-8"))
                self.assertEqual(self.started(config), 0)

    def test_missing_or_malformed_setting_starts_the_call(self):
        """설정이 없거나 모양이 틀리면 Hermes 는 호출을 시작한다. 그래서 모든 profile 에 값을 적어 둔다."""
        for config in ({}, {"auxiliary": None}, {"auxiliary": {"background_review": False}},
                       {"auxiliary": {"background_review": {}}}):
            with self.subTest(config=config):
                self.assertEqual(self.started(config), 1)

    def test_every_automatic_start_goes_through_the_gate(self):
        """답을 끝내는 두 경로는 설정을 보는 함수로만 되돌아보기를 시작하고, 직접 시켰다는 표시를 붙이지 않는다."""
        for relative in ("agent/turn_finalizer.py", "agent/codex_runtime.py"):
            with self.subTest(file=relative):
                source = (self.root / relative).read_text(encoding="utf-8")
                self.assertIn("_spawn_background_review", source)
                self.assertNotIn("_spawn_background_review_now", source)
                self.assertNotIn("spawn_background_review_thread", source)
                self.assertNotIn("explicit=True", source)


if __name__ == "__main__":
    unittest.main()
