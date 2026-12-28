"""Hermes 의 모델 목록에서 고를 수 있는 모델만 남기는 `hermes_models.py` 를 검사한다.

Hermes 의 목록과 모델 정보는 대역이다. 실제 함수로는 `hermes/tests/live/grok_subscription/run.py` 가 본다.
"""

import sys
import threading
import types
from unittest import mock

import dashboard_profile_api_support as support

PATTERN = "^grok-[a-z0-9]+([.-][a-z0-9]+)*$"


def info(inputs, outputs=("text",)):
    return {"modalities": {"input": list(inputs), "output": list(outputs)}}


class HermesModelsTest(support.ProfileApiRouteTest):
    def setUp(self):
        super().setUp()
        self.module = sys.modules[self.plugin.__name__ + ".hermes_models"]
        self.known = {"grok-4.6": info(["text", "image"]), "grok-text-1": info(["text"]),
                      "grok-imagine-image": info(["text", "image"], ["image"])}
        self.registry = {"xai": {"models": self.known}}
        models_dev = types.ModuleType("agent.models_dev")
        models_dev.fetch_models_dev = lambda: self.registry
        models_dev.get_model_capabilities = self.capabilities
        patch = mock.patch.dict(sys.modules, {"agent.models_dev": models_dev})
        patch.start()
        self.addCleanup(patch.stop)
        self.reader = self.module.Reader("xai", lambda: [*self.known, "grok-new-9", "other-1"], lambda name: ["low", "high"])

    def capabilities(self, provider, model):
        self.assertEqual(provider, "xai")
        row = self.known.get(model)
        return None if row is None else types.SimpleNamespace(supports_vision="image" in row["modalities"]["input"])

    def test_lists_only_models_that_take_pictures_and_answer_in_text(self):
        """사진을 받고 글로 답하는 모델만 두고, 뺀 모델마다 까닭을 낸다"""
        catalog = self.reader.catalog(PATTERN, 10)

        self.assertEqual(catalog.models, [{"id": "grok-4.6", "label": "grok-4.6", "efforts": ["low", "high"]}])
        self.assertEqual(catalog.omitted, [{"id": "grok-text-1", "reason": "NO_IMAGE_INPUT"},
                                           {"id": "grok-imagine-image", "reason": "NO_TEXT_OUTPUT"},
                                           {"id": "grok-new-9", "reason": "UNKNOWN"}])
        self.assertTrue(catalog.read)

    def test_keeps_the_last_list_when_model_info_cannot_be_read(self):
        """모델 정보를 읽지 못하면 모든 모델을 빼지 않고 마지막 목록을 읽지 못했다는 표시와 함께 낸다"""
        for broken in ({}, {"xai": {"models": {}}}, {"xai": None}):
            first = self.reader.catalog(PATTERN, 10)
            self.registry = broken
            last = self.reader.catalog(PATTERN, 10)
            self.assertEqual((last.models, last.omitted, last.read), (first.models, first.omitted, False), broken)
            self.registry = {"xai": {"models": self.known}}
        self.assertTrue(self.reader.catalog(PATTERN, 10).read)

    def test_does_not_wait_when_asked_not_to(self):
        """기다리지 말라고 하면 아직 읽지 않은 목록을 바로 답한다"""
        started = threading.Event()
        release = threading.Event()
        readers = []

        def fetch_models():
            readers.append(threading.current_thread())
            started.set()
            release.wait(10)
            return self.registry

        models_dev = sys.modules["agent.models_dev"]
        with mock.patch.object(models_dev, "fetch_models_dev", fetch_models):
            try:
                self.assertEqual(self.reader.catalog(PATTERN, 0), ([], None, False, ()))
            finally:
                release.set()
                self.assertTrue(started.wait(10))
                readers[0].join(10)
                self.assertFalse(readers[0].is_alive())


if __name__ == "__main__":
    support.unittest.main()
