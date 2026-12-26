import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import { createElement, type ComponentType } from "react";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import { loadScreenModule } from "./avatar-sheet.ts";
import { taggedParts, visibleText } from "./screen-html.ts";

/**
 * 시스템이 실행하지 못한 승인 카드의 까닭 글과 단추를 실제 부품으로 그려 본다(docs/features/agent/work-tree/spec.md 의 REQ8).
 * 「다시 시도」 와 「닫기」 를 누른 뒤의 흐름은 approval-retry.spec.ts 가 본다.
 */

const { UnexecutedApprovalCard, awaitingUnexecuted } = loadScreenModule<{
  UnexecutedApprovalCard: ComponentType<Record<string, unknown>>;
  awaitingUnexecuted: (action: unknown) => boolean;
}>(
  join(
    import.meta.dirname,
    "../../src/components/chat/unexecuted-approval.tsx",
  ),
);

const ACTION = {
  actionId: "0f0e0d0c-0b0a-4908-8706-0504030201c1",
  toolName: "write_note",
  title: "메모 쓰기",
  status: "REJECTED",
  argsJson: JSON.stringify({ title: "장보기" }),
  errorCode: "not_executable",
  contentDraft: null,
  acknowledgedAt: null,
};

/** 카드의 까닭 글과 단추 이름이다. `can` 은 서버의 `retry` 이고, null 이면 다시 시도를 주지 않는 대화다. */
function card(errorCode: string, can: boolean | null) {
  const html = renderToStaticMarkup(
    createElement(UnexecutedApprovalCard, {
      action: { ...ACTION, errorCode },
      retry:
        can === null
          ? null
          : { can: (id: string) => can && id === ACTION.actionId, want() {} },
      onChanged() {},
    }),
  );
  return {
    text: visibleText(html),
    reason: taggedParts(html, "unexecuted-reason")[0].text,
    buttons: [...html.matchAll(/<button[^>]*>(.*?)<\/button>/g)].map(
      ([, body]) => visibleText(body),
    ),
  };
}

test("실행하지 못한 승인 카드는 제목과 대상, 까닭마다 정한 글을 보인다", () => {
  for (const [errorCode, reason] of [
    ["not_executable", "실행하지 못했어요"],
    ["hidden_args", "다 보이지 않는 내용이 있어 실행하지 않았어요"],
    ["connection_changed", "연결이 바뀌어 실행하지 않았어요"],
    ["policy_denied", "정책상 실행할 수 없어요"],
  ]) {
    const shown = card(errorCode, true);
    assert.equal(shown.reason, reason);
    assert.ok(shown.text.includes("메모 쓰기"));
    assert.ok(shown.text.includes("장보기"));
  }
});

test("「다시 시도」 는 서버가 허락한 승인에만 있고, 정책이 막은 승인에는 서버 값과 상관없이 없으며 「닫기」 는 늘 있다", () => {
  assert.deepEqual(card("connection_changed", true).buttons, [
    "닫기",
    "다시 시도",
  ]);
  assert.deepEqual(card("not_executable", false).buttons, ["닫기"]);
  assert.deepEqual(card("not_executable", null).buttons, ["닫기"]);
  assert.deepEqual(card("policy_denied", true).buttons, ["닫기"]);
});

test("확인했거나 사람이 거절했거나 원고 카드가 보이는 줄은 실행하지 못한 카드로 그리지 않는다", () => {
  assert.equal(awaitingUnexecuted(ACTION), true);
  for (const other of [
    { acknowledgedAt: "2026-12-04T04:00:00Z" },
    { errorCode: null },
    { errorCode: "task_stopped" },
    { status: "PENDING" },
    { contentDraft: { jobId: 1 } },
  ])
    assert.equal(
      awaitingUnexecuted({ ...ACTION, ...other }),
      false,
      JSON.stringify(other),
    );
});
