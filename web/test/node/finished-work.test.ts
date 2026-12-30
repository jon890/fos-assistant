import assert from "node:assert/strict";
import test from "node:test";
import {
  chatHref,
  dayHeading,
  foldAgentRows,
  groupByDay,
  hasDetail,
  innerTexts,
  itemTitle,
  lineText,
  memberText,
  resultLines,
  rowKindText,
  rowStateText,
  type FinishedItem,
  type FinishedKind,
  type FinishedState,
} from "../../src/lib/finished-work.ts";

/** 「할 일」 화면 완료한 일의 날짜 묶음, 접기, 줄과 펼친 글을 본다(todo-screen 스펙 REQ3, REQ4, DECISION10, DECISION20, DECISION25). */

function item(
  key: string,
  kind: FinishedKind,
  day: string,
  extra: Partial<FinishedItem> = {},
): FinishedItem {
  return {
    key,
    kind,
    state: "DONE",
    finishedAt: `${day}T03:00:00Z`,
    day,
    title: key,
    agent: null,
    detail: {
      result: null,
      errorCode: null,
      dueAt: null,
      target: null,
      acknowledgeNotice: null,
      ask: null,
      lines: [],
      members: [],
    },
    chat: null,
    files: [],
    ...extra,
  };
}

const when = (iso: string) => `[${iso}]`;

test("날짜 머리는 응답의 오늘을 기준으로 오늘, 어제, 그 앞은 월일과 요일이다", () => {
  assert.equal(dayHeading("2026-12-04", "2026-12-04"), "오늘");
  assert.equal(dayHeading("2026-12-03", "2026-12-04"), "어제");
  assert.equal(dayHeading("2026-12-02", "2026-12-04"), "12월 2일(수)");
  assert.equal(dayHeading("2026-11-28", "2026-12-04"), "11월 28일(토)");
  // 달과 해를 넘어도 어제다.
  assert.equal(dayHeading("2026-12-31", "2027-01-01"), "어제");
});

test("날짜 묶음은 응답 순서대로 최근 날짜부터다", () => {
  const days = groupByDay({
    today: "2026-12-04",
    from: "2026-11-28",
    to: "2026-12-04",
    earlier: false,
    items: [
      item("a", "TASK", "2026-12-04"),
      item("b", "AGENT", "2026-12-04"),
      item("c", "FOLLOW_UP", "2026-12-03"),
      item("d", "APPROVAL", "2026-11-28"),
    ],
  });
  assert.deepEqual(
    days.map((day) => [day.heading, day.items.map((row) => row.key)]),
    [
      ["오늘", ["a", "b"]],
      ["어제", ["c"]],
      ["11월 28일(토)", ["d"]],
    ],
  );
});

test("비서가 한 일만 다섯 줄을 넘으면 접고 다른 종류는 접지 않는다", () => {
  const rows = [
    item("task", "TASK", "2026-12-04"),
    ...Array.from({ length: 7 }, (_, i) =>
      item(`log${i}`, "AGENT", "2026-12-04"),
    ),
    item("follow", "FOLLOW_UP", "2026-12-04"),
  ];
  const folded = foldAgentRows(rows, false);
  assert.equal(folded.hidden, 2);
  assert.deepEqual(
    folded.shown.map((row) => row.key),
    ["task", "log0", "log1", "log2", "log3", "log4", "follow"],
  );
  assert.equal(foldAgentRows(rows, true).shown.length, 9);
  assert.equal(foldAgentRows(rows.slice(0, 6), false).hidden, 0);
});

test("종류 글은 스펙의 이름이고, 상태는 완료 열이 이미 말한 끝남만 빼고 보인다", () => {
  assert.deepEqual(
    (["TASK", "FOLLOW_UP", "APPROVAL", "AGENT"] as const).map((kind) =>
      rowKindText(item("t", kind, "2026-12-04")),
    ),
    ["맡긴 일", "할 일", "승인한 일", "비서가 한 일"],
  );
  assert.deepEqual(
    (["DONE", "FAILED", "DROPPED", "UNKNOWN"] as const).map((state) =>
      rowStateText(item("t", "TASK", "2026-12-04", { state })),
    ),
    [null, "실패", "그만둠", "결과 모름"],
  );
});

test("맡긴 일 제목은 목표나 결과이고 개별 동작은 제목에 쓰지 않는다", () => {
  const agent = { code: "shop", name: "쇼핑 담당", icon: null, color: null };
  const bare = item("t", "TASK", "2026-12-04", { title: null, agent });
  const line = {
    kind: "AGENT" as const,
    title: "지출 기록 수정",
    target: "가계부",
    state: "DONE" as const,
    finishedAt: "",
  };
  const files = [
    {
      id: 1,
      title: "가격 비교",
      path: "a.html",
      type: "HTML" as const,
      deleted: false,
    },
  ];
  const result = "운동화 세 켤레를 찾았어요.";
  const named = [
    { ...bare, detail: { ...bare.detail, result, lines: [line] }, files },
    { ...bare, detail: { ...bare.detail, lines: [line] }, files },
    { ...bare, files },
  ];
  assert.deepEqual(named.map(itemTitle), [result, "가격 비교", "가격 비교"]);
  assert.deepEqual(named.map(rowKindText), ["맡긴 일", "맡긴 일", "맡긴 일"]);
  // 이름이 있으면 결과는 펼친 자리에만 있다.
  const stored = { ...named[0]!, title: "운동화 찾기" };
  assert.equal(itemTitle(stored), "운동화 찾기");
  assert.deepEqual(resultLines(stored, when), [result]);
  // 제목으로 올린 문장은 펼친 자리에 되풀이하지 않는다.
  assert.deepEqual(resultLines(named[0]!, when), []);

  // 실패한 일도 그 전에 한 동작을 제목으로 쓰지 않는다.
  assert.equal(
    itemTitle({ ...named[1]!, state: "FAILED", files: [] }),
    "쇼핑 담당에게 맡긴 일",
  );
  assert.deepEqual(innerTexts({ ...named[1]!, state: "FAILED" }), [
    "가계부 · 지출 기록 수정 · 했어요",
  ]);
  assert.equal(itemTitle(bare), "쇼핑 담당에게 맡긴 일");
  assert.equal(rowKindText(bare), null);
  assert.match(
    itemTitle(item("t", "TASK", "2026-12-04", { title: null })),
    /에게 맡긴 일$/,
  );
});

test("펼쳐서 더 볼 것이 없는 맡긴 일과 비서가 한 일은 펼치지 않는다", () => {
  const bare = item("t", "TASK", "2026-12-04", { title: null });
  const told = {
    ...bare,
    detail: { ...bare.detail, result: "장보기를 마쳤어요." },
  };
  assert.equal(hasDetail(told), false);
  assert.equal(hasDetail({ ...told, state: "FAILED" }), true);
  assert.equal(
    hasDetail({
      ...told,
      chat: {
        conversationId: "c1",
        executionId: 1,
        messageId: null,
        card: null,
      },
    }),
    true,
  );
  assert.equal(hasDetail(item("l", "AGENT", "2026-12-04")), false);
  assert.equal(hasDetail(item("f", "FOLLOW_UP", "2026-12-04")), true);
});

test("맡긴 일을 펼친 결과는 끝남이면 첫 문장, 실패면 까닭, 그만둠이면 그만뒀어요다", () => {
  const base = item("t", "TASK", "2026-12-04");
  const done = {
    ...base,
    detail: { ...base.detail, result: "장보기를 마쳤어요." },
  };
  assert.deepEqual(resultLines(done, when), ["장보기를 마쳤어요."]);
  const failed = { ...base, state: "FAILED" as FinishedState };
  assert.deepEqual(resultLines(failed, when), [
    "끝내지 못했어요. 원인을 확인하지 못했어요",
  ]);
  for (const errorCode of ["HERMES_RUN_TIMEOUT", "HERMES_TIMEOUT"]) {
    assert.deepEqual(
      resultLines({ ...failed, detail: { ...base.detail, errorCode } }, when),
      ["응답을 기다리다 시간이 다 됐어요"],
    );
  }
  const unknownCode = {
    ...failed,
    detail: { ...base.detail, errorCode: "UNCLASSIFIED" },
  };
  assert.deepEqual(resultLines(unknownCode, when), [
    "끝내지 못했어요. 원인을 확인하지 못했어요",
  ]);
  const busy = {
    ...failed,
    detail: { ...base.detail, errorCode: "HERMES_BUSY" },
  };
  assert.deepEqual(resultLines(busy, when), ["요청이 많아 거절됨"]);
  assert.deepEqual(resultLines({ ...base, state: "DROPPED" }, when), [
    "그만뒀어요",
  ]);
});

test("할 일을 펼친 결과는 기한과 끝남 또는 하지 않음을 보여 준다", () => {
  const base = item("f", "FOLLOW_UP", "2026-12-04");
  const due = {
    ...base,
    detail: { ...base.detail, dueAt: "2026-12-05T00:00:00Z" },
  };
  assert.deepEqual(resultLines(due, when), [
    "기한 [2026-12-05T00:00:00Z]",
    "끝남",
  ]);
  assert.deepEqual(resultLines({ ...base, state: "DROPPED" }, when), [
    "하지 않음",
  ]);
});

test("승인한 일을 펼친 결과는 제목과 대상, 결과이고 확인한 결과 모름은 안내 없이 결과 모름 글, 실행하지 못한 실패는 까닭 글이다", () => {
  const base = item("a", "APPROVAL", "2026-12-04", { title: "메일 보내기" });
  const target = { ...base, detail: { ...base.detail, target: "Gmail" } };
  assert.deepEqual(resultLines(target, when), ["메일 보내기, Gmail", "했어요"]);
  assert.deepEqual(resultLines({ ...target, state: "FAILED" }, when), [
    "메일 보내기, Gmail",
    "실패했어요",
  ]);
  assert.deepEqual(resultLines({ ...target, state: "DROPPED" }, when), [
    "메일 보내기, Gmail",
    "그만뒀어요",
  ]);
  const unknown = {
    ...target,
    state: "UNKNOWN" as FinishedState,
    detail: { ...target.detail, acknowledgeNotice: "CONTENT_DRAFT" as const },
  };
  assert.deepEqual(resultLines(unknown, when), [
    "메일 보내기, Gmail",
    "결과를 모르겠어요",
  ]);
  const refused = (errorCode: string) => ({
    ...target,
    state: "FAILED" as FinishedState,
    detail: { ...target.detail, errorCode },
  });
  assert.deepEqual(resultLines(refused("policy_denied"), when), [
    "메일 보내기, Gmail",
    "정책상 실행할 수 없어요",
  ]);
  assert.deepEqual(resultLines(refused("connection_changed"), when), [
    "메일 보내기, Gmail",
    "연결이 바뀌어 실행하지 않았어요",
  ]);
  assert.deepEqual(resultLines(refused("not_executable"), when), [
    "메일 보내기, Gmail",
    "실행하지 못했어요",
  ]);
});

test("비서가 한 일을 펼치면 부탁한 말과 쓰기 줄이고, 끝나지 않은 줄이 앞이며 부탁한 말이 없으면 쓰기 줄만이다", () => {
  const base = item("l", "AGENT", "2026-12-04");
  const line = (title: string, state: FinishedState) => ({
    kind: "AGENT" as const,
    title,
    target: "가계부",
    state,
    finishedAt: "",
  });
  const lines = [
    line("지출 기록 수정", "DONE"),
    line("지출 기록 추가", "UNKNOWN"),
    line("예산 수정", "DONE"),
    line("분류 추가", "FAILED"),
  ];
  const asked = {
    ...base,
    detail: { ...base.detail, ask: "분류 좀 해줘", lines },
  };
  assert.deepEqual(resultLines(asked, when), ["부탁한 말: 분류 좀 해줘"]);
  assert.deepEqual(innerTexts(asked), [
    "가계부 · 지출 기록 추가 · 결과를 모르겠어요",
    "가계부 · 분류 추가 · 실패했어요",
    "가계부 · 지출 기록 수정 · 했어요",
    "가계부 · 예산 수정 · 했어요",
  ]);
  assert.deepEqual(resultLines(base, when), []);
});

test("맡긴 일 안의 줄과 승인 묶음의 건 글이다", () => {
  assert.equal(
    lineText({
      kind: "AGENT",
      title: "메일 보내기",
      target: "Gmail",
      state: "DONE",
      finishedAt: "",
    }),
    "Gmail · 메일 보내기 · 했어요",
  );
  assert.equal(
    lineText({
      kind: "AGENT",
      title: "화면을 눌렀다",
      target: null,
      state: "DONE",
      finishedAt: "",
    }),
    "화면을 눌렀다 · 했어요",
  );
  assert.equal(
    lineText({
      kind: "APPROVAL",
      title: "메일 보내기",
      target: "Gmail",
      state: "FAILED",
      finishedAt: "",
    }),
    "메일 보내기, Gmail · 실패했어요",
  );
  assert.equal(
    memberText({ actionId: "x", state: "DONE", label: "a@example.com" }, 0),
    "a@example.com · 했어요",
  );
  assert.equal(
    memberText({ actionId: "x", state: "DONE", label: null }, 1),
    "2번째 · 했어요",
  );
});

test("대화에서 보기 주소는 답이면 at, 질문 메시지면 atMessage 이고 카드 열쇠를 붙인다", () => {
  assert.equal(
    chatHref({
      conversationId: "c1",
      executionId: 12,
      messageId: null,
      card: "task:12",
    }),
    "/chat/c1?at=12&card=task%3A12",
  );
  assert.equal(
    chatHref({
      conversationId: "c1",
      executionId: null,
      messageId: 7,
      card: "task:3",
    }),
    "/chat/c1?atMessage=7&card=task%3A3",
  );
  assert.equal(
    chatHref({
      conversationId: "c1",
      executionId: 5,
      messageId: null,
      card: null,
    }),
    "/chat/c1?at=5",
  );
});
