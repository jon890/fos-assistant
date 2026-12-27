import { handoffActions, type Handoff, type HandoffNeed } from "./handoff.ts";

/**
 * 넘겨받은 화면 아래 얇은 줄의 한 줄 글과 두 단추의 뜻이다. 글과 뜻은 `docs/features/browser/handoff-screen/design.md` 의
 * 「한 줄의 글」 과 「진입점마다 단추」 가 갖는다. 스펙 REQ11, DECISION35 가 바뀌면 이 파일과 그 단위 테스트만 고친다.
 */

/** 넘기기 종류마다 정해 둔 글이다. 사이트 이름이 있으면 앞에 붙인다. 카드처럼 화면에서 할 일을 말한다. */
const STAGE_TEXT: Record<
  HandoffNeed,
  { text: string; join: "" | "에서" | "에" | " " }
> = {
  LOGIN: { text: "로그인해 주세요", join: "에서" },
  CAPTCHA: { text: "그림 글자를 넣어 주세요", join: "에서" },
  DEVICE_CHECK: { text: "본인 인증을 마쳐 주세요", join: "에서" },
  BOT_CHECK: { text: "사람 확인 칸을 눌러 주세요", join: "에서" },
  UNEXPECTED_PAGE: {
    text: "비서의 설명을 보고 필요한 것을 해 주세요",
    join: "에서",
  },
  HUMAN_BROWSER: {
    text: "직접 쓰는 동안 비서가 멈췄어요",
    join: "",
  },
  CONNECTION: { text: "서비스 연결이 필요해요", join: "" },
  SIMPLE_AUTH: { text: "간편인증을 해 주세요", join: "에서" },
  PAYMENT: { text: "결제해 주세요", join: "에서" },
  PAYMENT_AUTH: { text: "결제 인증을 마쳐 주세요", join: "에서" },
  TAB_CHECK: { text: "열린 탭을 확인해 주세요", join: "에" },
  HUMAN_STEP: { text: "마지막 단추를 직접 눌러 주세요", join: "에서" },
};

/** 정해 둔 글이다. 예: 「<사이트>에서 사람 확인 칸을 눌러 주세요」, 「<사이트>에서 결제해 주세요」. 이름이 없으면 글만 쓴다. */
export function stageText(need: HandoffNeed, siteName: string | null): string {
  const { text, join } = STAGE_TEXT[need];
  if (!siteName || join === "") return text;
  return join === " " ? `${siteName} ${text}` : `${siteName}${join} ${text}`;
}

/**
 * 정해 둔 글에 붙일 사이트 이름이다. 서버가 넘기기 응답에 `siteName` 을 주면 그것이다. Control Plane 이 낸 넘기기(사람 몫 단추, 사람이
 * 쥔 브라우저)만 서버가 탭 주소로 정해 준다. 그 이름이 없으면 플러그인이 낸 넘기기는 플러그인 이름이고, Control Plane 이 낸 넘기기는
 * 플러그인 이름이 「에이전트의 브라우저 조작」 같은 공용 이름이라 붙이지 않는다(설계 DECISION6).
 */
export function handoffSiteName(handoff: Handoff): string | null {
  const named = handoff.siteName?.trim();
  if (named) return named;
  if (handoff.need === "HUMAN_STEP" || handoff.need === "HUMAN_BROWSER")
    return null;
  return handoff.connectorTitle;
}

/** 비서 글 아래 작은 글에 보일 넘기기 종류다(설계 「웹의 비서 글(4번)」 의 `stageKind` 표). */
const STAGE_KIND: Record<HandoffNeed, string> = {
  LOGIN: "로그인",
  CAPTCHA: "보안 확인",
  DEVICE_CHECK: "본인 인증",
  BOT_CHECK: "사람 확인",
  UNEXPECTED_PAGE: "화면 확인",
  HUMAN_BROWSER: "직접 쓰기",
  CONNECTION: "서비스 연결",
  SIMPLE_AUTH: "간편인증",
  PAYMENT: "결제",
  PAYMENT_AUTH: "결제 인증",
  TAB_CHECK: "탭 확인",
  HUMAN_STEP: "마지막 단추",
};

/** 넘기기 종류의 짧은 이름이다. 예: 「보안 확인」. */
export function stageKind(need: HandoffNeed): string {
  return STAGE_KIND[need];
}

/**
 * 얇은 줄에 보일 비서 글이다(스펙 REQ7). 비었으면 null 이다. 넘긴 화면의 주소가 바뀌었으면 「화면이 바뀌었어요」 글이 앞서도록
 * null 이다. 비서 글이 다 마쳤는지 알리는 글(REQ6)을 가리지 않게 한다. 결제 화면을 새로 띄웠으면 그 글이 앞서도록 null 이다
 * (payment-handoff 스펙 DECISION25).
 */
export function stageGuide(
  guide: string | null | undefined,
  changed: boolean,
  reopened = false,
): string | null {
  const text = guide?.trim();
  if (!text || changed || reopened) return null;
  return text;
}

/** 낱말 끝 글자의 받침으로 목적격 조사를 고른다. 한글이 아니면 「를」 이다. */
export function objectParticle(word: string): "를" | "을" {
  const last = word.trim().codePointAt(word.trim().length - 1) ?? 0;
  if (last < 0xac00 || last > 0xd7a3) return "를";
  return (last - 0xac00) % 28 === 0 ? "를" : "을";
}

/**
 * 만료된 결제 화면 대신 새로 띄운 넘기기에 서버가 `note` 로 적는 글이다. 서버의 `PaymentHandoffService.REOPENED_NOTE` 와 같다
 * (docs/features/connectors/payment-handoff/design.md 의 「화면(PR3)」).
 */
export const PAYMENT_REOPENED_NOTE = "결제 화면이 만료돼 새로 띄웠어요";

/**
 * 만료된 결제 화면 대신 새로 띄운 넘기기면 참이다. `note` 를 확인 안내나 앞서 닫은 결제의 글이 쓰면 `reopened` 로 안다.
 * 비서의 화면 조작이 결제 단추 앞에서 멈춰 넘긴 주문서(`HUMAN_STEP`)는 서버가 준 `reopened` 로만 안다. 다른 넘기기의 `note` 는 한 줄에 쓰지 않는다.
 */
export function paymentReopened(
  handoff: Pick<Handoff, "need" | "note" | "reopened">,
) {
  if (handoff.need === "HUMAN_STEP") return handoff.reopened === true;
  if (handoff.need !== "PAYMENT" && handoff.need !== "PAYMENT_AUTH")
    return false;
  return (
    handoff.reopened === true || handoff.note?.trim() === PAYMENT_REOPENED_NOTE
  );
}

/**
 * 얇은 줄의 한 줄이다. 넘긴 화면이 바뀌었으면 왼쪽 단추를 누르라고 알린다(스펙 REQ6, DECISION33). 결제 화면을 새로 띄웠으면 그
 * 까닭이 정해 둔 글과 비서 글보다 앞선다(payment-handoff 스펙 DECISION25). 비서가 결제를 이미 보냈으면 결제하라고 하지 않고 남은
 * 단계를 마치라고 한다. 아니면 정해 둔 글이다(REQ11).
 */
export function stageLine({
  need,
  siteName,
  changed,
  doneLabel,
  reopened = false,
  paymentSent = false,
}: {
  need: HandoffNeed;
  siteName: string | null;
  changed: boolean;
  doneLabel: string;
  /** 만료된 결제 화면 대신 새로 띄운 넘기기다(`paymentReopened`) */
  reopened?: boolean;
  /** 비서가 결제를 이미 보낸 뒤 넘긴 화면이다 */
  paymentSent?: boolean;
}): string {
  if (changed)
    return `화면이 바뀌었어요. 다 마치셨으면 ${doneLabel}${objectParticle(doneLabel)} 눌러 주세요`;
  if (reopened) return PAYMENT_REOPENED_NOTE;
  if (paymentSent)
    return `${siteName ? `${siteName}에서 ` : ""}인증 같은 남은 단계를 마쳐 주세요`;
  return stageText(need, siteName);
}

/** 얇은 줄의 글자 단추 하나다. `done` 과 `stop` 은 넘기기를 닫고, `fold` 는 화면만 접는다. */
export type StageAction = { label: string; kind: "done" | "stop" | "fold" };

/** 화면을 연 곳이다. 넘기기 카드(알림 진입 포함)와 로그인 카드다. */
export type StageEntry =
  | { kind: "handoff"; need: HandoffNeed; paymentSent?: boolean }
  | { kind: "login"; doneLabel: string };

/**
 * 진입점마다 두 단추다(스펙 REQ4, DECISION35). 넘기기 카드는 카드의 두 단추와 같은 이름과 뜻이다. 로그인 카드는 왼쪽이 카드의 완료이고
 * 오른쪽 「그만할래요」 는 화면만 접는다. 로그인 포기는 카드에 남은 단추가 맡는다.
 */
export function stageActions(entry: StageEntry): [StageAction, StageAction] {
  if (entry.kind === "login")
    return [
      { label: entry.doneLabel, kind: "done" },
      { label: "그만할래요", kind: "fold" },
    ];
  const [done, stop] = handoffActions(entry.need, entry.paymentSent);
  return [
    { label: done.label, kind: "done" },
    { label: stop.label, kind: "stop" },
  ];
}
