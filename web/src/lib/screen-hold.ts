/**
 * 화면 위 띠의 상태다. 판정은 `docs/features/browser/browser-lock/design.md` 의 「PR2 화면과 API」 화면 표와 스펙 REQ2(DECISION37 개정)가 갖는다.
 *
 * - `agent`: 에이전트가 쓰는 중. 「직접 할게요」 가 있다
 * - `approved`: 가져오기를 막는 승인한 작업을 마무리하는 중. 단추가 없다
 * - `taken`: 사람이 「직접 할게요」 로 가져온 차례. 「돌려주기」 가 있다
 * - `handed`: 비서가 넘기기 카드로 부탁해 맡긴 차례. 「다 했어요」 가 있다
 * - `idle`: 아무도 쓰지 않아 보기 전용. 「직접 할게요」 가 있다
 */
export type HoldBandKind = "agent" | "approved" | "taken" | "handed" | "idle";

/** 띠 하나다. 사람이 아닌 주인이면 원격 화면이 보기 전용이다. */
export type HoldBand = {
  kind: HoldBandKind;
  /** 띠에 붙는 일 이름. 없으면 띠 글만 보인다 */
  label: string | null;
  /** 이름을 누르면 갈 대화. 열 수 없는 대화면 null 이고 이름은 글로만 보인다 */
  conversationId: string | null;
  /** 부탁받은 차례면 띠의 「다 했어요」 가 마칠 카드 */
  handoffId: string | null;
  /** 부탁받은 차례에서 띠의 카드 말고 남은 부탁 카드 수 */
  more: number;
};

/** 서버의 `owner` 사건과 `GET /api/v1/browser` 의 `owner` 다. */
export type ScreenOwner = {
  owner: "AGENT" | "APPROVED" | "HUMAN" | "NONE";
  human?: "TAKEN" | "HANDED" | null;
  work?: {
    label: string;
    conversationId?: string | null;
    handoffId?: string | null;
  } | null;
  more?: number;
};

/** 옛 서버의 `hold` 사건이다. `owner` 사건이 오지 않으면 이것과 탭의 `agent` 로 그린다. */
export type LegacyHold = { human: boolean; approved: boolean };

/**
 * 띠를 고른다. `owner` 가 있으면 그것으로 정하고, 없으면(옛 서버) 옛 `hold` 와 지금 탭의 `agent` 로 정한다.
 * 옛 서버에서 아무도 쓰지 않으면 띠가 없고 입력이 간다.
 *
 * @param watchingAgentTab 옛 서버에서 지금 보는 탭을 에이전트가 쥐었는가
 */
export function holdBand(
  owner: ScreenOwner | null,
  hold: LegacyHold,
  watchingAgentTab: boolean,
): HoldBand | null {
  if (owner) return ownerBand(owner);
  if (hold.human) return band("taken");
  if (!watchingAgentTab) return null;
  return band(hold.approved ? "approved" : "agent");
}

/** 띠가 있으면 원격 화면이 보기 전용인가. 사람만 입력한다(스펙 DECISION27). */
export function blocksInput(band: HoldBand | null): boolean {
  return band !== null && band.kind !== "taken" && band.kind !== "handed";
}

/** 막힌 화면을 누르면 「직접 하시겠어요?」 를 묻는 띠인가. 승인한 작업 중에는 묻지 않는다. */
export function asksTakeOver(band: HoldBand | null): boolean {
  return band?.kind === "agent" || band?.kind === "idle";
}

/** 띠의 「다 했어요」 뒤에 남는 부탁 카드 수를 붙인 이름이다. 예: 「쿠팡 로그인 외 1건」. */
export function bandLabel(band: HoldBand): string | null {
  if (!band.label) return null;
  return band.kind === "handed" && band.more > 0
    ? `${band.label} 외 ${band.more}건`
    : band.label;
}

function ownerBand(owner: ScreenOwner): HoldBand {
  const work = owner.work ?? null;
  const kind: HoldBandKind =
    owner.owner === "AGENT"
      ? "agent"
      : owner.owner === "APPROVED"
        ? "approved"
        : owner.owner === "HUMAN"
          ? owner.human === "HANDED"
            ? "handed"
            : "taken"
          : "idle";
  if (kind === "taken" || kind === "idle") return band(kind);
  return {
    kind,
    label: work?.label ?? null,
    conversationId: work?.conversationId ?? null,
    handoffId: kind === "handed" ? (work?.handoffId ?? null) : null,
    more: kind === "handed" ? (owner.more ?? 0) : 0,
  };
}

function band(kind: HoldBandKind): HoldBand {
  return { kind, label: null, conversationId: null, handoffId: null, more: 0 };
}
