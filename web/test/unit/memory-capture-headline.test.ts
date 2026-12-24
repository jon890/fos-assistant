import assert from "node:assert/strict";
import { test } from "node:test";
import type { MemoryCapture } from "../../src/lib/memory-capture-api.ts";
import {
  captureHeadline,
  documentCapture,
  forgetCapture,
} from "../../src/lib/memory-capture-headline.ts";

const capture = (overrides: Partial<MemoryCapture>): MemoryCapture => ({
  id: 1,
  memoryId: 2,
  executionId: 3,
  answerExecutionId: 3,
  kind: "CREATED",
  status: "ACCEPTED",
  title: "이사 준비",
  content: "다음 달 15일까지",
  alwaysInject: false,
  revision: 1,
  createdAt: "2026-12-03T00:00:00Z",
  ...overrides,
});

test("기억 항목의 기록은 지금 문구 그대로다", () => {
  assert.equal(captureHeadline(capture({})), "기억했어요");
  assert.equal(
    captureHeadline(capture({ kind: "UPDATED" })),
    "기억을 고쳤어요",
  );
  assert.equal(
    captureHeadline(capture({ kind: "PROPOSED", status: "PROPOSED" })),
    "받아들이면 기억해요",
  );
  assert.equal(documentCapture(capture({})), false);
});

test("지식 문서의 기록은 지식 문구로 보이고 고치기를 숨긴다", () => {
  const document = { document: true, documentKey: "moving" };
  assert.equal(captureHeadline(capture(document)), "지식에 남겼어요");
  assert.equal(
    captureHeadline(capture({ ...document, kind: "UPDATED" })),
    "지식을 고쳤어요",
  );
  assert.equal(
    captureHeadline(capture({ ...document, kind: "ARCHIVED", archive: true })),
    "지식을 보관했어요",
  );
  assert.equal(documentCapture(capture(document)), true);
});

test("지식 문서 제안은 새 문서, 대신하기, 보관을 나누어 알린다", () => {
  const proposal = {
    document: true,
    kind: "PROPOSED" as const,
    status: "PROPOSED" as const,
  };
  assert.equal(
    captureHeadline(capture({ ...proposal, documentKey: "moving" })),
    "받아들이면 지식에 남겨요",
  );
  assert.equal(
    captureHeadline(
      capture({
        ...proposal,
        documentKey: null,
        replacedTitles: ["이사 준비"],
      }),
    ),
    "받아들이면 이 문서를 대신해요",
  );
  assert.equal(
    captureHeadline(
      capture({
        ...proposal,
        documentKey: null,
        archive: true,
        replacedTitles: ["이사 준비"],
      }),
    ),
    "받아들이면 보관해요",
  );
});

test("대화에서 지운 기록은 지웠어요 문구로 보이고 지식 문서여도 같다", () => {
  assert.equal(
    captureHeadline(capture({ kind: "FORGOTTEN", status: "FORGOTTEN" })),
    "지웠어요",
  );
  assert.equal(
    captureHeadline(capture({ kind: "FORGOTTEN_PART" })),
    "기억 일부를 지웠어요",
  );
  assert.equal(
    captureHeadline(
      capture({ kind: "FORGOTTEN", status: "FORGOTTEN", document: true }),
    ),
    "지웠어요",
  );
  assert.equal(forgetCapture(capture({ kind: "FORGOTTEN" })), true);
  assert.equal(forgetCapture(capture({ kind: "CREATED" })), false);
});
