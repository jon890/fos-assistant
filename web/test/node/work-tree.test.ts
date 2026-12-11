import assert from "node:assert/strict";
import test from "node:test";
import {
  failedApprovals,
  findRetryTarget,
  itemTitle,
  kindLabel,
  nowText,
  retryHref,
  retryText,
  stepText,
  withoutFinished,
  type WorkTreeItem,
  type WorkTreeNow,
  type WorkTreeStep,
  type WorkTreeView,
} from "../../src/lib/work-tree.ts";
import { roomEntryQuery } from "../../src/lib/notification.ts";
import {
  fileHref,
  fileTitle,
  type FinishedFile,
} from "../../src/lib/finished-work.ts";

/**
 * 「할 일」 보드 작업 카드의 종류 이름, 지금 단계 글, 단계 글, 완료와 겹친 열쇠 빼기, 실행하지 못한 승인의 다시 시도 글을 본다
 * (docs/features/agent/work-tree/design.md 의 「지금 단계」, 「보드 화면(PR2)」, 「실행하지 못한 승인」).
 */

const SHOPPING = {
  code: "shopping",
  name: "쇼핑 담당",
  icon: null,
  color: null,
};

function now(extra: Partial<WorkTreeNow> = {}): WorkTreeNow {
  return {
    wait: null,
    need: null,
    label: null,
    progress: null,
    done: null,
    total: null,
    dueAt: null,
    refusal: null,
    retry: false,
    ...extra,
  };
}

function step(extra: Partial<WorkTreeStep> = {}): WorkTreeStep {
  return {
    kind: "APPROVAL",
    title: null,
    text: null,
    state: null,
    need: null,
    agent: null,
    actionId: null,
    refusal: null,
    retry: false,
    question: null,
    answered: false,
    ...extra,
  };
}

function item(extra: Partial<WorkTreeItem> = {}): WorkTreeItem {
  return {
    key: "approval:a1",
    kind: "APPROVAL",
    column: "WAITING",
    title: "장바구니 담기",
    agent: null,
    changedAt: null,
    now: now({ wait: "APPROVAL", label: "장바구니 담기" }),
    steps: [],
    chat: null,
    elsewhere: false,
    ended: false,
    files: [],
    ...extra,
  };
}

test("기다리는 카드의 종류 이름은 승인할 일, 답할 질문, 넘기기 단계별 이름이고 진행 중이거나 실패한 승인은 승인한 일이다", () => {
  assert.equal(kindLabel(item()), "승인할 일");
  assert.equal(kindLabel(item({ column: "RUNNING", now: now() })), "승인한 일");
  assert.equal(
    kindLabel(
      item({ now: now({ wait: "APPROVAL", refusal: "not_executable" }) }),
    ),
    "승인한 일",
  );
  assert.equal(kindLabel(item({ kind: "ASK" })), "답할 질문");
  assert.equal(
    kindLabel(item({ kind: "HANDOFF", now: now({ need: "login" }) })),
    "로그인할 일",
  );
  assert.equal(
    kindLabel(item({ kind: "HANDOFF", now: now({ need: "connection" }) })),
    "연결할 일",
  );
  assert.equal(
    kindLabel(item({ kind: "HANDOFF", now: now({ need: "captcha" }) })),
    "내 브라우저에서 할 일",
  );
  assert.equal(kindLabel(item({ kind: "TASK" })), "맡긴 일");
  assert.equal(kindLabel(item({ kind: "FOLLOW_UP" })), "할 일");
});

test("맡긴 일 카드에 이름이 없으면 제목은 대화 카드 머리처럼 맡은 에이전트 이름으로 만든다", () => {
  assert.equal(
    itemTitle(item({ kind: "TASK", title: null, agent: SHOPPING })),
    "쇼핑 담당에게 맡긴 일",
  );
  assert.equal(
    itemTitle(item({ kind: "TASK", title: "두유 주문", agent: SHOPPING })),
    "두유 주문",
  );
});

test("지금 단계 글은 기다리는 것, 실패 까닭, 진행 한 줄이고 큰 작업은 끝난 수를 앞에 붙인다", () => {
  assert.equal(nowText(item()), "승인을 기다려요");
  assert.equal(
    nowText(
      item({ kind: "HANDOFF", now: now({ wait: "HANDOFF", need: "login" }) }),
    ),
    "로그인을 기다려요",
  );
  assert.equal(
    nowText(item({ now: now({ wait: "APPROVAL", refusal: "policy_denied" }) })),
    "정책상 실행할 수 없어요",
  );
  assert.equal(
    nowText(item({ column: "RUNNING", now: now() })),
    "실행하고 있어요",
  );
  assert.equal(
    nowText(
      item({
        kind: "TASK",
        column: "WAITING",
        now: now({ wait: "APPROVAL", label: "결제하기", done: 2, total: 5 }),
      }),
    ),
    "5개 중 2개 끝남 · 결제하기: 승인을 기다려요",
  );
  assert.equal(
    nowText(
      item({
        kind: "TASK",
        column: "RUNNING",
        now: now({
          progress: {
            text: "상품을 찾고 있어요",
            toolName: null,
            connector: null,
          },
        }),
      }),
    ),
    "상품을 찾고 있어요",
  );
  assert.equal(
    nowText(item({ kind: "TASK", column: "RUNNING", now: now() })),
    "하는 중이에요",
  );
});

test("단계 글은 이름과 상태이고 하위 작업은 맡은 에이전트를 앞에 붙이며 실패한 승인은 까닭 글이다", () => {
  assert.equal(
    stepText(step({ title: "우유", state: "PENDING" }), 0),
    "우유 · 승인을 기다려요",
  );
  assert.equal(
    stepText(step({ title: null, state: "SUCCEEDED" }), 1),
    "2번째 · 했어요",
  );
  assert.equal(
    stepText(
      step({
        kind: "SUBTASK",
        title: "상품 찾기",
        agent: SHOPPING,
        state: "FAILED",
      }),
      0,
    ),
    "쇼핑 담당 · 상품 찾기 · 실패했어요",
  );
  assert.equal(
    stepText(step({ title: "글 올리기", refusal: "hidden_args" }), 0),
    "글 올리기 · 다 보이지 않는 내용이 있어 실행하지 않았어요",
  );
  assert.equal(
    stepText(step({ kind: "QUESTION", title: "색", answered: false }), 0),
    "색 · 답을 기다려요",
  );
});

test("두 응답 사이에 완료로 옮겨 간 열쇠는 대기와 진행 중에서 빠진다", () => {
  const items = [item({ key: "approval:a1" }), item({ key: "approval:a2" })];
  assert.deepEqual(
    withoutFinished(items, new Set(["approval:a1"])).map((row) => row.key),
    ["approval:a2"],
  );
});

test("실행하지 못한 승인은 단계마다, 승인 한 건이면 작업 하나로 다시 시도와 닫기 대상이 된다", () => {
  assert.deepEqual(
    failedApprovals(
      item({
        now: now({ wait: "APPROVAL", refusal: "not_executable", retry: true }),
      }),
    ),
    [{ actionId: "a1", refusal: "not_executable", retry: true, label: null }],
  );
  const group = item({
    key: "approvals:b1",
    steps: [
      step({
        actionId: "b1",
        title: "우유",
        refusal: "policy_denied",
        retry: false,
      }),
      step({ actionId: "b2", title: "두유", state: "PENDING" }),
    ],
  });
  assert.deepEqual(failedApprovals(group), [
    { actionId: "b1", refusal: "policy_denied", retry: false, label: "우유" },
  ]);
  assert.deepEqual(failedApprovals(item()), []);
});

function view(waiting: WorkTreeItem[]): WorkTreeView {
  return { waiting, running: [] };
}

test("승인 작업의 다시 시도 글은 제목과 대상이고, 가려진 글로 막혔으면 끝에 가려지는 내용 없이를 붙인다", () => {
  const single = item({
    now: now({
      wait: "APPROVAL",
      label: "장바구니 담기",
      refusal: "connection_changed",
      retry: true,
    }),
  });
  const target = findRetryTarget(view([single]), "a1");
  assert.ok(target);
  assert.equal(target.retry, true);
  assert.equal(
    retryText(target, { title: "장바구니 담기", target: "우유 2개" }),
    `실행하지 못한 "장바구니 담기"(우유 2개)을 다시 해 줘`,
  );
  assert.equal(
    retryText(target, { title: null, target: null }),
    `실행하지 못한 "장바구니 담기"을 다시 해 줘`,
  );
  const hidden = findRetryTarget(
    view([
      item({
        now: now({
          wait: "APPROVAL",
          label: "글 올리기",
          refusal: "hidden_args",
          retry: true,
        }),
      }),
    ]),
    "a1",
  );
  assert.ok(hidden);
  assert.equal(
    retryText(hidden, { title: "글 올리기", target: null }),
    `실행하지 못한 "글 올리기"을 다시 해 줘 가려지는 내용 없이`,
  );
});

test("맡긴 일 안의 실패는 일이 열려 있으면 그 하위 작업을 다시 해 달라고, 끝났으면 같은 에이전트에게 다시 맡겨 달라고 보낸다", () => {
  const subtask = step({
    kind: "SUBTASK",
    title: "상품 담기",
    agent: SHOPPING,
    actionId: "c1",
    refusal: "not_executable",
    retry: true,
  });
  const work = item({
    key: "work:7",
    kind: "TASK",
    title: "이사 준비",
    steps: [subtask],
  });
  const open = findRetryTarget(view([work]), "c1");
  assert.ok(open);
  assert.equal(
    retryText(open, { title: "장바구니 담기", target: null }),
    `"이사 준비" 의 "상품 담기" 을 다시 해 줘. "장바구니 담기" 을 실행하지 못했어`,
  );
  const ended = findRetryTarget(view([{ ...work, ended: true }]), "c1");
  assert.ok(ended);
  assert.equal(
    retryText(ended, { title: "장바구니 담기", target: null }),
    `쇼핑 담당에게 "상품 담기" 을 다시 맡겨 줘. "장바구니 담기" 을 실행하지 못했어`,
  );
});

test("하위 작업이 돌고 있거나 정책이 막은 실패는 서버의 retry 가 거짓이라 다시 시도 대상이 아니고, 모르는 번호는 찾지 못한다", () => {
  const running = item({
    key: "work:8",
    kind: "TASK",
    column: "RUNNING",
    steps: [
      step({
        kind: "SUBTASK",
        actionId: "d1",
        refusal: "not_executable",
        retry: false,
      }),
    ],
  });
  assert.equal(
    findRetryTarget({ waiting: [], running: [running] }, "d1")?.retry,
    false,
  );
  assert.equal(findRetryTarget(view([item()]), "zz"), null);
});

test("보드의 다시 시도 주소는 홈을 거쳐 기본 대화로 간다", () => {
  assert.equal(
    retryHref("0b6f1c2e-0000-4000-8000-000000000001"),
    "/?retry=0b6f1c2e-0000-4000-8000-000000000001",
  );
});

test("홈이 기본 대화로 넘길 때 공개 번호 모양의 retry 만 옮기고 잘못된 값은 버린다", () => {
  const id = "0b6f1c2e-0000-4000-8000-000000000001";
  assert.equal(roomEntryQuery({ retry: id }), `?retry=${id}`);
  assert.equal(roomEntryQuery({ retry: "../../x" }), "");
  assert.equal(roomEntryQuery({ retry: [id, id] }), "");
  assert.equal(roomEntryQuery({ retry: id, other: "1" }), `?retry=${id}`);
});

test("완료한 맡긴 일의 결과물은 넣은 파일이 내 파일 화면, 대화 결과물이 그 대화의 결과물 주소이고 지운 파일은 링크가 없다", () => {
  const file = (extra: Partial<FinishedFile>): FinishedFile => ({
    id: 5,
    title: null,
    path: "report/결과.html",
    type: "HTML",
    deleted: false,
    ...extra,
  });
  const conversation = "0190f5b4-0000-7000-8000-000000000001";
  assert.equal(
    fileHref(file({ type: "FILE", path: "vault/a.xlsx" }), null),
    "/files?item=5",
  );
  assert.equal(
    fileHref(file({}), conversation),
    `/api/chat/conversations/${conversation}/files/report/${encodeURIComponent("결과.html")}`,
  );
  assert.equal(fileHref(file({}), null), null);
  assert.equal(
    fileHref(file({ deleted: true, type: "FILE" }), conversation),
    null,
  );
  assert.equal(fileTitle(file({ title: "가격 비교" })), "가격 비교");
  assert.equal(fileTitle(file({})), "결과.html");
});
