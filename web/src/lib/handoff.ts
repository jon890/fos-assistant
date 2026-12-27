/**
 * 사람이 해야 하는 단계다. Control Plane 의 `HandoffNeed` 와 같은 목록이다. `PAYMENT` 와 `TAB_CHECK` 는 플러그인이 아니라 주문서 채우기의
 * 결과 판정이 적는다(`docs/adr/ADR-20261113-purchase-checkout.md`). `HUMAN_STEP` 은 에이전트의 화면 조작이 사람만 할 단추 앞에서 멈춘
 * 것이다(`docs/features/browser/agent-browser/design.md`).
 */
import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered, SameValues } from "@/lib/contract-fields";
import { safeLoginReopen, type LoginReopen } from "./closed-login.ts";
export type HandoffNeed =
  | "LOGIN"
  | "CAPTCHA"
  | "DEVICE_CHECK"
  | "BOT_CHECK"
  | "UNEXPECTED_PAGE"
  | "HUMAN_BROWSER"
  | "CONNECTION"
  | "SIMPLE_AUTH"
  | "PAYMENT"
  | "PAYMENT_AUTH"
  | "TAB_CHECK"
  | "HUMAN_STEP";

export const HANDOFF_NEEDS: readonly HandoffNeed[] = [
  "LOGIN",
  "CAPTCHA",
  "DEVICE_CHECK",
  "BOT_CHECK",
  "UNEXPECTED_PAGE",
  "HUMAN_BROWSER",
  "CONNECTION",
  "SIMPLE_AUTH",
  "PAYMENT",
  "PAYMENT_AUTH",
  "TAB_CHECK",
  "HUMAN_STEP",
];

/** 닫힌 로그인 카드를 닫은 까닭이다. 마침, 사람이 그만둠, 기한 지남, 이미 끝난 일, 새 카드로 바뀜, 다른 사이트로 바꿈이다. */
const LOGIN_CLOSED_REASONS = [
  "DONE",
  "STOPPED",
  "LOGIN_EXPIRED",
  "INVALID",
  "REPLACED",
  "SITE_CHANGED",
] as const;
export type LoginClosedReason = (typeof LOGIN_CLOSED_REASONS)[number];

/** 대화의 화면 넘기기 카드 하나다. 카드는 이 응답으로만 그린다. 모델이 쓴 글은 `note` 하나뿐이고 글로만 보인다. */
export type Handoff = {
  handoffId: string;
  connectorId: string;
  connectorTitle: string;
  need: HandoffNeed;
  /** 그 넘기기를 띄운 실행 트리의 루트 번호다. 카드가 달릴 답의 실행 번호다 */
  originExecutionId?: number | null;
  /**
   * 플러그인이 남긴 「내 브라우저」 탭의 id 다. Control Plane 이 낸 넘기기와 응답을 잃은 탭 확인(`TAB_CHECK`), 탭을 만들기 전에 멈춘
   * `HUMAN_BROWSER` 에서는 null 이다. 웹은 이 값을 쓰지 않고 모양만 본다.
   */
  tab: string | null;
  createdAt: string;
  /** 결제 넘기기에서 확인한 최종 결제 금액(원)이다. 다른 단계이거나 읽지 못했으면 null 이다. */
  finalAmountKrw: number | null;
  /** 결제 넘기기에서 승인한 예상 합계(원)다. 다른 단계이거나 읽지 못했으면 null 이다. */
  expectedTotalKrw: number | null;
  /** 카드에 보일 한 줄이다. 비서가 멈춘 단계를 쓴 글이나 확인 안내다. 없으면 칸이 없다. */
  note?: string;
  /** 비서가 보낸 예매 결제에서 사람이 승인한 회차의 상품 이름, 극장, 날짜, 시각, 상영관이다. 결제를 보내기 전에 넘긴 주문서와 예매가 아닌 넘기기에는 칸이 없다. */
  showtime?: string;
  /** 비서가 결제를 이미 보낸 뒤 넘긴 결제 화면이다. 결제 전이라고 안내하지 않는다. 아니면 칸이 없다. */
  paymentSent?: boolean;
  /** 만료된 결제 화면 대신 새로 띄운 화면이다. `note` 는 확인 안내나 앞서 닫은 결제의 글이 써서 따로 온다. 아니면 칸이 없다. */
  reopened?: boolean;
  /** 이 사이트에 앞서 보낸 간편인증 요청이 갔는지 서버가 모른다. 휴대폰을 먼저 확인하라는 안내를 보인다. 아니면 칸이 없다. */
  authUnconfirmed?: boolean;
  /** 넘겨받은 화면의 한 줄에 보일 비서 글이다(40자까지). 카드 제목과 알림에는 쓰지 않는다. 없으면 null 이다. */
  guide: string | null;
  /** Control Plane 이 낸 넘기기의 사이트 이름이다. 플러그인 넘기기와 정하지 못한 넘기기는 null 이다. 넘겨받은 화면의 정해 둔 글에 붙인다. */
  siteName: string | null;
  /** 닫힌 로그인 카드의 닫은 까닭이다. 열린 카드면 null 이거나 칸이 없다. */
  closedReason?: LoginClosedReason | null;
  replacementId?: string | null;
  /** 시간이 지나 닫힌 로그인 카드의 다시 열기 상태다. 다시 열 수 없으면 null 이거나 칸이 없다. */
  reopen?: LoginReopen | null;
};

/** 만든 차례로 놓은 넘기기다. 서버는 최신 것부터 주는데, 대화에서는 오래된 카드가 위에 온다. */
export function handoffsInOrder<T extends Pick<Handoff, "createdAt">>(
  handoffs: readonly T[],
): T[] {
  // 시각이 같으면 서버 차례의 반대가 만든 차례다.
  return handoffs
    .toReversed()
    .sort((a, b) => Date.parse(a.createdAt) - Date.parse(b.createdAt));
}

/**
 * 사용자가 넘기라고 해서 넘긴 카드의 한 줄(`note`)이다. 새 종류 없이 이 글로 그 카드를 알아본다. Control Plane 의
 * `ControlPlaneApprovals.USER_ASKED_NOTE` 와 같아야 한다.
 */
export const USER_ASKED_NOTE = "말씀하신 대로 화면을 넘겼어요.";

/**
 * 단계마다 카드 제목과 「다 했어요」 가 보내는 글의 가운데 문장이다. 보낼 때는 `handoffDoneText` 가 사이트 이름과 끝 말을 붙인다. 제목은 Control Plane 의 `HandoffNeed.title()` 과 같다.
 * 어휘는 `browser/docs/adr/ADR-20261111-connector-handoff.md` 의 「정한 것」 이 갖는다.
 */
export const HANDOFF_TEXT: Record<
  HandoffNeed,
  { title: string; done: string }
> = {
  LOGIN: {
    title: "로그인 화면이 떴어요",
    done: "로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.",
  },
  CAPTCHA: {
    title: "그림 글자 확인이 떴어요",
    done: "그림 글자 확인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.",
  },
  DEVICE_CHECK: {
    title: "본인 인증이 떴어요",
    done: "본인 인증을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.",
  },
  BOT_CHECK: {
    title: "사람 확인이 떴어요",
    done: "사람 확인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.",
  },
  UNEXPECTED_PAGE: {
    title: "화면을 넘겼어요",
    done: "화면을 확인했어요. 멈춘 단계부터 이어서 해 주세요.",
  },
  HUMAN_BROWSER: {
    title: "직접 쓰시는 동안 비서가 멈췄어요",
    done: "먼저 뜬 카드의 일을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.",
  },
  CONNECTION: {
    title: "서비스 연결이 필요해요",
    done: "연결을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.",
  },
  // 간편인증을 마친 화면은 새로 연 인증 탭에 남아 비서가 지금 화면을 다시 읽게 한다. Control Plane 의 `HandoffLoginContinuation` 과 같은 글이다
  SIMPLE_AUTH: {
    title: "간편인증이 필요해요",
    done: "간편인증 카드를 마쳤어요. 지금 화면을 다시 읽고 끝났는지 확인해 주세요. 안 끝났으면 다시 요청하지 말고 알려 주고, 끝났으면 멈춘 단계부터 이어서 해 주세요.",
  },
  PAYMENT: {
    title: "결제 차례예요",
    done: "결제를 마쳤어요. 주문을 확인해 주세요.",
  },
  PAYMENT_AUTH: {
    title: "결제 인증 화면이 떴어요",
    done: "결제 인증을 마쳤어요. 주문을 확인해 주세요.",
  },
  TAB_CHECK: {
    title: "주문서 결과를 확인하지 못했어요",
    done: "탭을 확인했어요.",
  },
  HUMAN_STEP: {
    title: "마지막 단추 앞에서 멈췄어요",
    done: "마지막 단추를 직접 눌렀어요. 그다음부터 이어서 해 주세요.",
  },
};

/**
 * 카드의 단추가 서버에 알리는 것이다. `DONE` 은 마쳤으니 이어 가라는 것이고 `STOP` 은 그만둔다는 것이다. 동작은
 * `docs/features/chat/mobile-default-chat/design.md` 의 「단추 닫기 API」 가 갖는다. `RETRY` 는 하위 작업의 막힌 주문서 준비 넘기기만
 * 받는 「다시 하기」 다(purchase-flow design 「막힌 넘기기의 다시 하기」). `DONE_UNCONFIRMED` 는 로그인됐는지 확인하지 못한 로그인 카드를 그대로
 * 이어 가는 것이다(in-chat-login design 「마침 단추의 화면 확인」). `DONE_AUTO` 는 로그인이 끝난 카드를 사람이 누르지 않아도 닫는 마침이다.
 */
export type HandoffOutcome =
  | "DONE"
  | "STOP"
  | "RETRY"
  | "DONE_UNCONFIRMED"
  | "DONE_AUTO";

/** 닫기 본문의 `outcome` 이 서버가 받는 값인가. */
export function isHandoffOutcome(value: unknown): value is HandoffOutcome {
  return (
    value === "DONE" ||
    value === "STOP" ||
    value === "RETRY" ||
    value === "DONE_UNCONFIRMED" ||
    value === "DONE_AUTO"
  );
}

/** 닫기 API 의 답이다. `CONTINUE` 에서만 이어 가는 글을 보낸다. `CHECKING` 은 결제 넘기기를 닫고 서버가 결제 화면을 확인하는 중이다. */
export type HandoffCloseResult =
  | "CONTINUE"
  | "RESUMED"
  | "CONNECTED"
  | "STOPPED"
  | "UNAVAILABLE"
  | "CHECKING"
  | "ALREADY_CLOSED";

const CLOSE_RESULTS: readonly HandoffCloseResult[] = [
  "CONTINUE",
  "RESUMED",
  "CONNECTED",
  "STOPPED",
  "UNAVAILABLE",
  "CHECKING",
  "ALREADY_CLOSED",
];

/**
 * 카드의 단추 하나다. 누르면 서버가 그 카드를 닫는다. `DONE` 은 처음 닫은 때만 `handoffDoneText` 의 글을 다음 메시지로 보낸다. `STOP` 은 글을
 * 보내지 않는다. 서버가 그 사이트 이름을 앞에 둔 안내로 비서의 짧은 마무리 답을 열고, 열지 못하면 알림 줄을 남긴다. 대화에 다른 일이 함께 있을 때 비서가
 * "이 일" 을 다른 일로 읽고 멈추던 것을 막는다.
 */
export type HandoffAction = {
  label: string;
  outcome: HandoffOutcome;
};

/**
 * 카드와 옆 패널이 보일 단추다. 결제 카드는 「결제했어요」 와 「사지 않을래요」 이고(사용자 결정 2026-11-16), 다른 카드는 「다 했어요」 와
 * 「그만할래요」 다(mobile-default-chat spec DECISION3, DECISION14). 결제하지 않고 탭만 닫아도 「결제를 마쳤어요」 를 보내던 것을 막는다.
 * 비서가 결제를 이미 보낸 결제 카드(`paymentSent`)는 그만둬도 결제가 취소되지 않아 결제 인증 카드의 단추를 쓴다.
 * 동작은 `docs/features/browser/user-browser/flow.md` 의 「대화 위 화면」 이 갖는다.
 */
export function handoffActions(
  need: HandoffNeed,
  paymentSent = false,
): HandoffAction[] {
  // 결제 단추를 누른 뒤의 인증이다. 어느 단추든 서버가 같은 주문을 읽어 결과를 정하고 이어 가는 글은 보내지 않는다.
  if (need === "PAYMENT_AUTH" || paymentSent)
    return [
      { label: "인증을 마쳤어요", outcome: "DONE" },
      { label: "인증하지 않을래요", outcome: "STOP" },
    ];
  if (need === "PAYMENT")
    return [
      { label: "결제했어요", outcome: "DONE" },
      { label: "사지 않을래요", outcome: "STOP" },
    ];
  return [
    { label: "다 했어요", outcome: "DONE" },
    { label: "그만할래요", outcome: "STOP" },
  ];
}

/** 이어 가는 글의 끝 말이다. 그 사이트의 일만 이어 가고 대화의 다른 일은 건드리지 않게 한다. */
export const HANDOFF_OTHERS_KEPT = "다른 일은 그대로 두세요.";

/**
 * 「다 했어요」 와 「결제했어요」 가 보내는 글이다. 단계의 글 앞에 사이트 이름을 붙이고 끝에 다른 일은 두라는 말을 붙인다. 대화에 멈춘 일이 여럿이어도
 * 비서가 "멈춘 단계" 를 그 사이트의 일로 읽게 한다. Control Plane 의 `HandoffLoginContinuation` 이 같은 모양으로 쓴다. 사이트 이름은 닫기 답의
 * `siteName` 이 있으면 그것이다. Control Plane 이 낸 로그인 카드는 플러그인 이름이 모두 같아 서버가 사이트 연결의 사이트나 남긴 탭의 주소로 정한다.
 */
export function handoffDoneText(
  handoff: Handoff,
  siteName: string | null = null,
): string {
  return `[${siteName ?? handoff.connectorTitle}] ${HANDOFF_TEXT[handoff.need].done} ${HANDOFF_OTHERS_KEPT}`;
}

/** 닫기 답의 사이트 이름을 읽는다. 없거나 글이 아니면 null 이다. */
export function safeHandoffCloseSite(value: unknown): string | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const siteName = (value as Record<string, unknown>).siteName;
  return typeof siteName === "string" && siteName.trim()
    ? siteName.trim().slice(0, 100)
    : null;
}

/** 닫기 API 의 응답을 읽는다. 모양이 틀리면 null 이다. */
export function safeHandoffClose(value: unknown): HandoffCloseResult | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const result = (value as Record<string, unknown>).result;
  return CLOSE_RESULTS.includes(result as HandoffCloseResult)
    ? (result as HandoffCloseResult)
    : null;
}

/**
 * 닫기 답을 받고 이어 가는 글을 보낼지다. 이 요청이 닫았고 이어 갈 수 있을 때(`CONTINUE`)만 보낸다. 그만뒀으면(`STOPPED`) 서버가 비서의
 * 마무리 답이나 알림 줄을 남기고, 다른 창이 먼저 닫았거나 이어 갈 수 없으면 보내지 않는다.
 */
export function handoffCloseSends(result: HandoffCloseResult): boolean {
  return result === "CONTINUE";
}

/** 결제를 보낸 뒤의 카드에 붙이는 안내다. 어느 단추를 눌러도 서버가 내역을 읽어 결과를 정한다. */
const PAYMENT_CHECKED_BY_ORDERS =
  "결제 결과는 주문 내역으로 확인해 알려 드려요.";

/** 카드 본문 끝의 안내다. 단추 이름을 그대로 쓴다. 비서가 결제를 이미 보냈으면 결과를 어떻게 확인하는지만 알린다. */
export function handoffDoneHint(
  need: HandoffNeed,
  paymentSent = false,
): string {
  if (paymentSent) return PAYMENT_CHECKED_BY_ORDERS;
  if (need === "PAYMENT_AUTH")
    return `인증을 마쳤으면 「인증을 마쳤어요」를, 결제하지 않을 거면 「인증하지 않을래요」를 눌러 주세요. ${PAYMENT_CHECKED_BY_ORDERS}`;
  return need === "PAYMENT"
    ? "결제했으면 「결제했어요」를, 사지 않을 거면 「사지 않을래요」를 눌러 주세요."
    : "마친 뒤 「다 했어요」를, 그만둘 거면 「그만할래요」를 눌러 주세요.";
}

/**
 * 옆 패널 대신 그 실행의 답 아래 카드로 그리는 단계다. 로그인은 로그인 카드, 연결 칸은 연결 카드, 간편인증은 간편인증 카드다
 * (`docs/features/browser/in-chat-login/design.md` 의 「PR1 카드의 자리(웹)」, 「PR5 연결 칸을 대화에서 받기」,
 * `docs/features/connectors/chat-service-connection/design.md` 의 「PR8 간편인증 카드」).
 */
export function inChatHandoff(need: HandoffNeed): boolean {
  return need === "LOGIN" || need === "CONNECTION" || need === "SIMPLE_AUTH";
}

/** 넘기기 응답의 `tab` 모양이다. 웹은 이 값을 쓰지 않고 모양만 본다. */
export const HANDOFF_TAB_PATTERN = /^[A-Za-z0-9]{1,128}$/;

function loginClosure(row: Record<string, unknown>): Partial<Handoff> {
  const result: Partial<Handoff> = {};
  if ("closedReason" in row)
    result.closedReason = row.closedReason as LoginClosedReason | null;
  if ("replacementId" in row)
    result.replacementId =
      typeof row.replacementId === "string" &&
      /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(row.replacementId)
        ? row.replacementId
        : null;
  if ("reopen" in row) result.reopen = safeLoginReopen(row.reopen);
  return result;
}

/** 응답 한 줄을 계약대로 읽는다. 모양이 틀린 줄은 버린다. */
export function safeHandoff(value: unknown): Handoff | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const row = value as Record<string, unknown>;
  const text = (key: string) =>
    typeof row[key] === "string" ? (row[key] as string) : null;
  const handoffId = text("handoffId");
  const connectorId = text("connectorId");
  const connectorTitle = text("connectorTitle");
  const need = text("need");
  const tab = row.tab === null ? null : text("tab");
  const createdAt = text("createdAt");
  if (
    !handoffId ||
    !connectorId ||
    !connectorTitle ||
    !createdAt ||
    !HANDOFF_NEEDS.includes(need as HandoffNeed) ||
    // 모르는 까닭으로 닫힌 카드를 열린 카드로 그리지 않게 버린다
    (row.closedReason != null &&
      !LOGIN_CLOSED_REASONS.includes(row.closedReason as LoginClosedReason)) ||
    // 탭 번호는 비어 와도 받는다. 웹은 그 값으로 화면을 고르지 않는다. 서버는 Control Plane 넘기기의 칸을 비워 보낸다
    (tab === null ? row.tab !== null : !HANDOFF_TAB_PATTERN.test(tab))
  )
    return null;
  return {
    handoffId,
    connectorId,
    connectorTitle,
    need: need as HandoffNeed,
    tab,
    createdAt,
    finalAmountKrw: won(row.finalAmountKrw),
    expectedTotalKrw: won(row.expectedTotalKrw),
    ...(typeof row.note === "string" && row.note.trim()
      ? { note: row.note.slice(0, 200) }
      : {}),
    // 상품 이름, 묶음 이름, 단추 글이 저마다 200자까지라 셋을 이은 글을 모두 받는다
    ...(shortText(row.showtime, 604)
      ? { showtime: shortText(row.showtime, 604)! }
      : {}),
    ...(row.paymentSent === true ? { paymentSent: true } : {}),
    ...(row.reopened === true ? { reopened: true } : {}),
    ...(row.authUnconfirmed === true ? { authUnconfirmed: true } : {}),
    ...(typeof row.originExecutionId === "number"
      ? { originExecutionId: won(row.originExecutionId) }
      : {}),
    // 비서 글과 서버가 정한 사이트 이름은 넘겨받은 화면의 한 줄에 쓴다(handoff-screen 스펙 REQ7, REQ11).
    // 사이트 이름의 100자는 계약 HandoffView.siteName 의 maxLength 와 같다
    guide: shortText(row.guide, 80),
    siteName: shortText(row.siteName, 100),
    ...loginClosure(row),
  };
}

/**
 * 짧은 글 칸이다. 글이면 앞뒤 빈칸을 지우고 `max` 자로 자른다. 비었거나 글이 아니면 null 이다. 글자 수는 서버
 * (`HandoffGuides`, `HandoffView`)처럼 코드 포인트로 세어 이모지 같은 글자를 반으로 자르지 않는다.
 */
function shortText(value: unknown, max: number): string | null {
  const text = typeof value === "string" ? value.trim() : "";
  return text ? Array.from(text).slice(0, max).join("") : null;
}

/** 원 단위 금액 칸이다. 0 이상 정수가 아니면 없는 것으로 본다. */
function won(value: unknown): number | null {
  return typeof value === "number" && Number.isSafeInteger(value) && value >= 0
    ? value
    : null;
}

/**
 * 패널이 넘긴 화면의 주소를 보는 상태다. `waiting` 은 바탕 화면의 첫 주소를 기다리고, `watching` 은 기준 주소와 비교한다.
 * 동작은 `docs/features/browser/handoff-screen/spec.md` 의 REQ6 이 갖는다.
 */
export type HandoffWatch =
  | { phase: "waiting" }
  | { phase: "watching"; base: string };

/** SSE 의 `screen` 사건에서 판정에 쓰는 칸이다. */
type ScreenUrl = { url: string; attached: boolean };

/** `#` 뒤 조각만 다른 주소는 같은 화면으로 본다. */
function withoutHash(url: string): string {
  const index = url.indexOf("#");
  return index === -1 ? url : url.slice(0, index);
}

/**
 * SSE 의 `screen` 사건 하나를 받아 다음 상태와, 넘긴 화면이 바뀌었는지를 돌려준다. 딸린 창(간편 로그인 팝업, 본인 인증 창)이 뜨거나
 * 닫히는 것은 화면이 바뀐 것으로 보지 않는다(browser-single-screen 스펙 DECISION26). 딸린 창이 아닌 화면의 주소만 본다.
 */
export function watchHandoffScreen(
  state: HandoffWatch,
  screen: ScreenUrl,
): { state: HandoffWatch; changed: boolean } {
  if (screen.attached) return { state, changed: false };
  if (state.phase === "waiting") {
    return {
      state: { phase: "watching", base: withoutHash(screen.url) },
      changed: false,
    };
  }
  return { state, changed: withoutHash(screen.url) !== state.base };
}

/**
 * 처음 읽은 뒤에 생기거나 다시 요청된 넘기기다. 받은 순서(최신 먼저)를 그대로 둔다. 같은 사이트의 연결을 다시 부탁하면 서버가 열린 카드의
 * 시각을 새로 적으므로(chat-service-connection 설계 「PR2 연결 도구」 의 4) 번호와 시각을 함께 본다.
 */
export function newHandoffs(
  seen: ReadonlySet<string>,
  handoffs: readonly Handoff[],
): Handoff[] {
  return handoffs.filter((handoff) => !seen.has(handoffKey(handoff)));
}

/** 새 넘기기를 알아보는 열쇠다. 번호와 넘긴 시각이다. */
export function handoffKey(handoff: Handoff): string {
  return `${handoff.handoffId}@${handoff.createdAt}`;
}

/** 결제 넘기기와 결제 뒤 인증 넘기기다. 사람이 두 단추 가운데 고르고, 이어 가라는 글이 맞지 않다. */
export function paymentHandoff(need: HandoffNeed): boolean {
  return need === "PAYMENT" || need === "PAYMENT_AUTH";
}

type S = components["schemas"];

/** 위 화면 타입이 계약의 넘기기 카드 칸을 모두 받는지 타입 검사가 본다. publicSiteName 은 지금 웹이 그리지 않아 화면 타입에 없고, 칸 이름만 여기 둔다. */
export const HANDOFF_CONTRACT_FIELDS: [
  ContractFieldsCovered<S["HandoffView"], Handoff>,
  SameValues<NonNullable<S["HandoffView"]["closedReason"]>, LoginClosedReason>,
] = [{ publicSiteName: undefined as never }, true];

/**
 * 카드에서 원격 화면을 여는 단계인가. `HUMAN_BROWSER` 는 다른 카드를 사람이 처리하는 동안 멈춘 것이라 열 화면이 없다. 먼저 뜬 카드를
 * 마치면 된다.
 */
export function opensScreen(need: HandoffNeed): boolean {
  return need !== "HUMAN_BROWSER" && need !== "CONNECTION";
}
