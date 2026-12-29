import assert from "node:assert/strict";
import test from "node:test";
import {
  handoffEntry,
  notificationHref,
  roomEntryQuery,
  unreadBadge,
  type NotificationView,
} from "../../src/lib/notification.ts";

const CONVERSATION_ID = "0f0e0d0c-0b0a-4908-8706-050403020100";

function view(overrides: Partial<NotificationView> = {}): NotificationView {
  return {
    id: "11111111-2222-4333-8444-555555555555",
    kind: "APPROVAL_REQUESTED",
    title: "승인을 기다리는 요청이 있어요",
    body: "메모 쓰기",
    targetType: "CONVERSATION",
    targetId: CONVERSATION_ID,
    createdAt: "2026-10-01T12:00:00Z",
    readAt: null,
    ...overrides,
  };
}

test("대화가 대상인 알림은 원래 대화가 아니라 기본 대화로 간다", () => {
  assert.equal(notificationHref(view({ kind: "APPROVAL_EXPIRED" })), "/");
  assert.equal(
    notificationHref(view({ kind: "EVENT_CHECK_REPORTED", targetId: null })),
    "/",
  );
});

test("승인 알림은 기본 대화의 「할 일」 탭을 여는 주소로 간다", () => {
  assert.equal(notificationHref(view()), "/?todo=open");
});

test("화면 넘기기 알림은 넘기기가 생긴 대화 번호를 붙여 기본 대화로 간다", () => {
  assert.equal(
    notificationHref(view({ kind: "HANDOFF_REQUESTED" })),
    `/?handoff=${CONVERSATION_ID}`,
  );
  assert.equal(
    notificationHref(view({ kind: "HANDOFF_REQUESTED", targetId: null })),
    "/?handoff=open",
  );
  assert.equal(
    notificationHref(view({ kind: "HANDOFF_REQUESTED", targetId: "../x" })),
    "/?handoff=open",
  );
});

test("알림 제목과 무관하게 기본 대화에서 넘기기 진입 값으로 처리한다", () => {
  assert.equal(
    notificationHref(
      view({
        kind: "HANDOFF_REQUESTED",
        title: "로그인 화면이 떴어요",
      }),
    ),
    `/?handoff=${CONVERSATION_ID}`,
  );
});

test("기본 대화로 넘길 때는 탭을 여는 두 값만 옮긴다", () => {
  assert.equal(roomEntryQuery({ todo: "open", next: "//evil" }), "?todo=open");
  assert.equal(
    roomEntryQuery({ handoff: "open", todo: ["open"] }),
    "?handoff=open",
  );
  assert.equal(
    roomEntryQuery({ handoff: CONVERSATION_ID }),
    `?handoff=${CONVERSATION_ID}`,
  );
  assert.equal(roomEntryQuery({ handoff: "x" }), "");
  assert.equal(roomEntryQuery({}), "");
});

test("넘기기 진입 값은 보고 있는 대화면 here, 다른 대화면 elsewhere 다", () => {
  const other = "11111111-2222-4333-8444-555555555555";
  assert.equal(handoffEntry(CONVERSATION_ID, CONVERSATION_ID), "here");
  assert.equal(handoffEntry("open", CONVERSATION_ID), "here");
  assert.equal(handoffEntry(other, CONVERSATION_ID), "elsewhere");
  assert.equal(handoffEntry("x", CONVERSATION_ID), null);
  assert.equal(handoffEntry(null, CONVERSATION_ID), null);
});

test("작업이 대상인 알림은 그 작업 주소로 간다", () => {
  const taskId = "99999999-8888-4777-8666-555555555555";
  assert.equal(
    notificationHref(
      view({ kind: "TASK_FAILED", targetType: "TASK", targetId: taskId }),
    ),
    `/tasks/${taskId}`,
  );
});

test("대상이 없는 알림은 갈 곳이 없다", () => {
  assert.equal(
    notificationHref(view({ targetType: null, targetId: null })),
    null,
  );
});

test("연결 다시 설치 알림은 공개 식별자 없이 관리자 연결 반영 확인 목록으로 간다", () => {
  assert.equal(
    notificationHref(
      view({
        kind: "CONNECTOR_REINSTALLED",
        targetType: "ADMIN_CONNECTIONS",
        targetId: null,
      }),
    ),
    "/admin/connections",
  );
});

test("배포 뒤 확인 실패 알림은 공개 식별자 없이 품질의 배포 뒤 확인 탭으로 간다", () => {
  assert.equal(
    notificationHref(
      view({
        kind: "QUALITY_CHECK_FAILED",
        targetType: "ADMIN_QUALITY",
        targetId: null,
      }),
    ),
    "/admin/quality/deploy-checks",
  );
});

test("저장한 로그인을 막은 알림은 공개 식별자 없이 외부 서비스 연결 화면으로 간다", () => {
  assert.equal(
    notificationHref(
      view({
        kind: "SAVED_LOGIN_BLOCKED",
        targetType: "SAVED_LOGINS",
        targetId: null,
      }),
    ),
    "/connections",
  );
});

test("읽지 않은 알림이 없으면 배지를 그리지 않는다", () => {
  assert.equal(unreadBadge(0), null);
  assert.equal(unreadBadge(-1), null);
});

test("읽지 않은 수는 그대로 보이고 99 를 넘으면 99+ 로 줄인다", () => {
  assert.equal(unreadBadge(5), "5");
  assert.equal(unreadBadge(99), "99");
  assert.equal(unreadBadge(100), "99+");
});

test("다시 연결 알림은 공개 식별자 없이 외부 서비스 연결 목록으로 간다", () => {
  assert.equal(
    notificationHref(
      view({
        kind: "EVENT_WATCH_FAILED",
        targetType: "CONNECTIONS",
        targetId: null,
      }),
    ),
    "/connections",
  );
});

test("개인 구독 알림은 주인에게는 AI 구독 화면, 관리자에게는 모델 화면으로 간다", () => {
  assert.equal(
    notificationHref(
      view({
        kind: "SUBSCRIPTION_TOKEN_REJECTED",
        targetType: "AI_SUBSCRIPTION",
        targetId: null,
      }),
    ),
    "/settings/ai-subscription",
  );
  assert.equal(
    notificationHref(
      view({
        kind: "SUBSCRIPTION_TOKEN_EXPIRING",
        targetType: "AI_SUBSCRIPTION",
        targetId: null,
      }),
    ),
    "/settings/ai-subscription",
  );
  assert.equal(
    notificationHref(
      view({
        kind: "SHARED_QUOTA_SWITCHED",
        targetType: "AI_SUBSCRIPTION",
        targetId: null,
      }),
    ),
    "/settings/ai-subscription",
  );
  assert.equal(
    notificationHref(
      view({
        kind: "SUBSCRIPTION_UNAVAILABLE",
        targetType: "ADMIN_MODELS",
        targetId: null,
      }),
    ),
    "/admin/models",
  );
});

test("셸 사용 알림은 실행 기록 화면으로 가고, 번호가 숫자가 아니면 갈 곳이 없다", () => {
  assert.equal(
    notificationHref(
      view({ kind: "SHELL_USED", targetType: "EXECUTION", targetId: "4242" }),
    ),
    "/executions/4242",
  );
  assert.equal(
    notificationHref(
      view({ kind: "SHELL_USED", targetType: "EXECUTION", targetId: "../x" }),
    ),
    null,
  );
  assert.equal(
    notificationHref(
      view({ kind: "SHELL_USED", targetType: "EXECUTION", targetId: null }),
    ),
    null,
  );
});

test("결과 메시지 알림은 그 결과를 낸 실행 번호를 붙여 기본 대화로 간다", () => {
  const target = (targetId: string | null) =>
    notificationHref(view({ targetType: "RESULT_MESSAGE", targetId }));
  assert.equal(target("42"), "/?result=42");
  assert.equal(target("../x"), "/");
  assert.equal(target(null), "/");
  assert.equal(roomEntryQuery({ result: "42" }), "?result=42");
  assert.equal(roomEntryQuery({ result: "4 2" }), "");
});

test("계좌 카드 알림은 카드 번호를 붙여 기본 대화로 가고, 넘기기 진입 값을 쓰지 않는다", () => {
  const cardId = "33333333-3333-4333-8333-333333333333";
  const target = (targetId: string | null) =>
    notificationHref(
      view({ kind: "HANDOFF_REQUESTED", targetType: "ACCOUNT_CARD", targetId }),
    );
  assert.equal(target(cardId), `/?account=${cardId}`);
  assert.equal(target("../x"), "/");
  assert.equal(target(null), "/");
  assert.equal(roomEntryQuery({ account: cardId }), `?account=${cardId}`);
  assert.equal(roomEntryQuery({ account: "x" }), "");
  assert.equal(roomEntryQuery({ account: [cardId] }), "");
});
