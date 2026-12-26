// 조작 대상이 지금 화면에 그대로인지 보는 규칙이다. 읽기 식의 원값에서 대상 줄을 만들고, Control Plane 이 보낸 대상과 대조한다.
//
// 대상 줄을 만드는 규칙은 Control Plane 의 PageReadScript.parse, 찾는 규칙은 PageRead.identity 와 PageRead.locate 와 같다.
// 두 구현은 tests/fixtures/service/targets.json 으로 대조한다(설계 "3단계 바꾸는 동작" 의 "대상 줄의 견본").

import { limits } from "./read-values.ts";

const KINDS = ["link", "button", "input", "select", "textarea", "editor"];
const REF = /^(?:f[1-9][0-9]{0,5})?e[1-9][0-9]{0,3}$/;
/** 끼워진 화면의 번호 부분이다. 최상위 요소면 빈 글이다. */
const frameOf = (ref: string) => ref.slice(0, ref.indexOf("e"));
const MAX_LABEL = 80;

/** 켜고 끄는 요소의 켜짐 상태다. 모르면 unknown, 켜고 끄는 요소가 아니면 빈 글이다. */
export type TargetState = boolean | "unknown" | "";

/** 응답과 대조에 쓰는 대상 줄이다. */
export interface TargetRow {
  ref: string;
  kind: string;
  label: string;
  human: boolean;
  state: TargetState;
}

/** 화면 전체의 요소 줄 하나다. 차례는 번호, 종류, 이름, 사람 몫 여부다. */
export type NameRow = [string, string, string, boolean];

/** Control Plane 이 단계에 적어 보낸 대상이다. rows 는 종류와 이름이 같은 요소가 여럿일 때만 온다. */
export interface Target extends TargetRow {
  rows?: NameRow[];
  clickMatch?: { key: string; names: number };
  /** 읽은 때의 aria-expanded 값이다. 읽기 식이 펼치기 요소로 본 대상에만 온다. */
  expanded?: "true" | "false";
}

/** 지금 화면의 요소 하나다. 대상 줄에 서비스가 단계를 해도 되는지 볼 칸을 더했다. */
export interface ScreenRow extends TargetRow {
  /** 사람 몫의 까닭이다. 읽기 식이 준 값 그대로다. */
  reason: string;
  /** 승인 없이 눌러도 되는가. */
  free: boolean;
  /** 읽기만 하는 범위가 넓힌 누르기로 받을 수 있는 요소인가. 읽기 식이 붙인 누르기 종류(click_kind)가 있는 단추와 링크다. */
  wide: boolean;
  /** 링크의 지금 목적지다. 링크가 아니면 빈 글이다. */
  href: string;
  clickKey?: string;
  expanded?: "true" | "false";
  /** 앞의 읽기에서 이 요소의 번호다. 같은 요소이고 종류와 이름, 둘레 글이 그대로일 때만 있다. */
  was?: string;
}

/** Control Plane 의 PageReadScript.clip 과 같다. 서로게이트 쌍을 자르지 않고 짝 없는 서로게이트는 U+FFFD 로 바꾼다. */
export function clip(value: string, max: number): string {
  let out = "";
  for (let i = 0; i < value.length && out.length < max; i++) {
    const code = value.charCodeAt(i);
    const next = value.charCodeAt(i + 1);
    if (code >= 0xd800 && code <= 0xdbff && next >= 0xdc00 && next <= 0xdfff) {
      if (out.length + 2 > max) break;
      out += value[i] + value[++i];
    } else out += code >= 0xd800 && code <= 0xdfff ? "\uFFFD" : value[i];
  }
  return out;
}

/**
 * 읽기 식의 원값에서 지금 화면의 요소 줄을 만든다. 요소 수 상한과 그 뒤의 사람 몫 요소 몫, 목적지가 공개 웹 주소가 아닌 링크를
 * 사람 몫으로 보는 것이 Control Plane 과 같다.
 */
export function screenRows(
  value: unknown,
  publicUrl: (url: string) => boolean,
): ScreenRow[] {
  const elements = (value as { elements?: unknown })?.elements;
  const out: ScreenRow[] = [];
  let payments = 0;
  let others = 0;
  let framed = 0;
  for (const raw of Array.isArray(elements) ? elements : []) {
    const row = (raw ?? {}) as Record<string, unknown>;
    const kind = typeof row.kind === "string" ? row.kind : "";
    const ref = typeof row.ref === "string" ? row.ref : "";
    if (!KINDS.includes(kind) || !REF.test(ref)) continue;
    const reason = typeof row.reason === "string" ? row.reason : "";
    if (frameOf(ref)) {
      // 끼워진 화면의 요소는 최상위 요소의 상한과 따로 센다. Control Plane 과 같다
      if (framed >= limits.MAX_FRAME_ELEMENTS) continue;
      framed++;
    } else if (out.length - framed >= limits.MAX_ELEMENTS) {
      // 상한 뒤의 구매 준비 단추(위임 가능하고 사람 몫이 아닌 단추)는 결제 단추와 같은 몫이다. Control Plane 과 같다
      const purchase = row.delegatable === true && row.human_only !== true;
      if (!purchase && row.human_only !== true) continue;
      if (
        (purchase || reason === "payment") &&
        payments < limits.MAX_PAYMENT_EXTRA
      )
        payments++;
      else if (others < limits.MAX_HUMAN_EXTRA - limits.MAX_PAYMENT_EXTRA)
        others++;
      else continue;
    }
    const href =
      kind === "link" && typeof row.href === "string" ? row.href : "";
    const human = (href !== "" && !publicUrl(href)) || row.human_only === true;
    const toggle = row.toggle === true && kind !== "select";
    out.push({
      ref,
      kind,
      label: clip(typeof row.label === "string" ? row.label : "", MAX_LABEL),
      human,
      state: toggle
        ? typeof row.checked === "boolean"
          ? row.checked
          : "unknown"
        : "",
      reason,
      href,
      ...(typeof row.click_key === "string" ? { clickKey: row.click_key } : {}),
      ...(typeof row.was === "string" ? { was: row.was } : {}),
      ...(row.expanded === "true" || row.expanded === "false"
        ? { expanded: row.expanded }
        : {}),
      free:
        !human &&
        row.free_click === true &&
        row.toggle !== true &&
        row.disabled !== true &&
        (kind === "link" ? href !== "" : kind === "button"),
      wide:
        !human &&
        (row.click_kind === "tab_like" || row.click_kind === "undecided") &&
        row.toggle !== true &&
        row.disabled !== true &&
        (kind === "link" || kind === "button"),
    });
  }
  return out;
}

export function targetRow(row: TargetRow): TargetRow {
  return {
    ref: row.ref,
    kind: row.kind,
    label: row.label,
    human: row.human,
    state: row.state,
  };
}

const sameName = (one: TargetRow, other: TargetRow) =>
  one.kind === other.kind && one.label === other.label;
const sameRow = (row: ScreenRow, [ref, kind, label, human]: NameRow) =>
  row.ref === ref &&
  row.kind === kind &&
  row.label === label &&
  row.human === human;

/** 일반 누르기가 받는, 이름만 바뀐 줄의 수와 그 줄이 대상과 떨어져 있어야 하는 줄 수다. */
const MAX_RENAMED = 3;
const NEAR_ROWS = 10;

/**
 * 남은 시간이나 추천 글처럼 스스로 바뀌는 이름 몇 개만 다른가. 번호, 종류, 사람 몫 여부는 모두 같아야 한다. 이름이 여럿 바뀌었거나 대상
 * 가까이에서 바뀌었으면 목록의 내용이 바뀐 것일 수 있어 받지 않는다.
 */
function sameButTicking(pairs: [ScreenRow, NameRow][], target: Target) {
  const at = pairs.findIndex(([row]) => row.ref === target.ref);
  const renamed = pairs.flatMap(([row, before], index) =>
    sameRow(row, before) ? [] : [index],
  );
  return (
    renamed.length <= MAX_RENAMED &&
    renamed.every((index) => {
      const [row, [ref, kind, label, human]] = pairs[index];
      return (
        Math.abs(index - at) > NEAR_ROWS &&
        sameRow({ ...row, label }, [ref, kind, label, human]) &&
        !sameName(row, target) &&
        !sameName({ ...target, kind, label }, target)
      );
    })
  );
}

/**
 * 화면의 요소 줄이 승인 때와 같은가. 요소가 상한보다 많으면 번호는 그대로여도 읽을 때마다 목록에 담긴 줄이 조금씩 다르다. 일반
 * 누르기({@code drift})는 그때 두 목록에 함께 있는 번호의 줄이 같고({@link sameButTicking}), 대상과 이름이 같은 요소의 번호도 모두 같아야 한다. 앞에 요소가 생기거나 사라지면 뒤 번호의
 * 줄이 달라져 받지 않는다.
 */
function sameRows(
  now: ScreenRow[],
  rows: NameRow[],
  target: Target,
  drift: boolean,
): boolean {
  if (!drift || Math.min(now.length, rows.length) < limits.MAX_ELEMENTS)
    return (
      rows.length === now.length &&
      (drift
        ? sameButTicking(
            now.map((row, index) => [row, rows[index]]),
            target,
          )
        : now.every((row, index) => sameRow(row, rows[index])))
    );
  const before = new Map(rows.map((row) => [row[0], row]));
  const common = now.filter((row) => before.has(row.ref));
  const refs = now
    .filter((row) => sameName(row, target))
    .map((row) => row.ref)
    .join();
  return (
    // 겹치는 번호가 적으면 같은 화면인지 알 수 없다
    common.length * 2 > now.length &&
    sameButTicking(
      common.map((row) => [row, before.get(row.ref)!]),
      target,
    ) &&
    refs ===
      rows
        .filter(([, kind, label]) =>
          sameName({ ...target, kind, label }, target),
        )
        .map(([ref]) => ref)
        .join()
  );
}

/**
 * 같은 번호의 요소가 승인 때와 같은가. 종류, 이름, 사람 몫 여부, 켜짐 상태가 같아야 하고, 이름이 같은 요소가 여럿이면 화면 전체의
 * 요소 줄도 같아야 한다({@link sameRows}). 번호가 밀린 것은 받지 않는다. 승인 지문과 같은 엄격한 비교다.
 *
 * @param drift 상한을 넘은 화면에서 담긴 줄이 조금 달라도 받는가. 승인, 구매, 결제의 조작에는 참을 주지 않는다
 */
export function unchanged(
  now: ScreenRow[],
  target: Target,
  drift = false,
): ScreenRow | null {
  const row = now.find((each) => each.ref === target.ref);
  if (
    !row ||
    !sameName(row, target) ||
    row.human !== target.human ||
    row.state !== target.state
  )
    return null;
  const several = now.filter((each) => sameName(each, target)).length > 1;
  if (several !== (target.rows !== undefined)) return null;
  return !several || sameRows(now, target.rows!, target, drift && !target.human)
    ? row
    : null;
}

/**
 * 앞 단계가 화면을 바꾼 뒤 대상을 다시 찾는다. 이름이 하나뿐이던 대상은 종류와 이름이 같은 요소가 정확히 하나이고 사람 몫 여부와
 * 켜짐 상태가 같을 때 그 요소다. 번호가 밀려도 찾는다. 이름이 여럿이던 대상은 엄격한 비교가 통할 때만 그 번호다.
 */
export function locate(now: ScreenRow[], target: Target): ScreenRow | null {
  if (target.rows !== undefined) return unchanged(now, target);
  const found = now.filter((each) => sameName(each, target));
  // 앞 단계 뒤에 다른 화면에만 남은 같은 이름의 요소는 그 대상이 아니다
  return found.length === 1 &&
    frameOf(found[0].ref) === frameOf(target.ref) &&
    found[0].human === target.human &&
    found[0].state === target.state
    ? found[0]
    : null;
}

/**
 * 번호가 밀렸어도 앞에서 읽은 바로 그 요소를 찾는다. 이름이 하나뿐이라는 것만으로는 찾지 않는다. 한 상품이 품절되면 다른 상품의 단추가 그 이름의
 * 하나뿐인 단추가 되기 때문이다.
 */
export function locateSame(now: ScreenRow[], target: Target): ScreenRow | null {
  if (target.rows !== undefined || target.human) return null;
  const row = locate(now, target);
  return row?.was === target.ref ? row : null;
}

/**
 * 펼치기 요소의 단일 누르기에서만 쓴다. 화면의 다른 곳이 바뀌어 번호가 밀려도, 종류와 이름이 같은 요소의 수가 그대로면 그 가운데 읽은
 * 때와 같은 차례의 요소를 고른다. 그 요소의 펼침 값, 사람 몫 여부, 켜짐 상태도 같아야 한다.
 */
export function locateExpander(
  now: ScreenRow[],
  target: Target,
): { row: ScreenRow; ordinal: number } | null {
  if (target.expanded === undefined || target.human) return null;
  const before = target.rows?.filter(
    ([, kind, label]) => kind === target.kind && label === target.label,
  );
  const ordinal = before ? before.findIndex(([ref]) => ref === target.ref) : 0;
  const names = now.filter((each) => sameName(each, target));
  if (ordinal < 0 || names.length !== (before?.length ?? 1)) return null;
  const row = names[ordinal];
  return !row.human &&
    row.state === target.state &&
    row.expanded === target.expanded
    ? { row, ordinal }
    : null;
}

/** 일반 클릭은 기존 번호를 먼저 대조한다. 번호가 밀렸으면 주변 글까지 일치하는 단추 하나를 찾는다. */
export function locateClick(
  now: ScreenRow[],
  target: Target,
  match: NonNullable<Target["clickMatch"]>,
):
  | { row: ScreenRow; requireClickKey: boolean }
  | "kind,label"
  | "name_count"
  | "click_key"
  | "human_only,state" {
  const names = now.filter((row) => sameName(row, target));
  if (names.length === 0) return "kind,label";
  if (names.length > match.names) return "name_count";
  const exact = unchanged(now, target);
  if (exact) return { row: exact, requireClickKey: false };
  const found = names.filter((row) => row.clickKey === match.key);
  if (found.length !== 1) return "click_key";
  return found[0].human || found[0].state !== ""
    ? "human_only,state"
    : { row: found[0], requireClickKey: true };
}

/** 요청의 대상 모양을 확인한다. 맞지 않으면 null 이다. */
export function parseTarget(input: unknown): Target | null {
  const target = (input ?? {}) as Record<string, unknown>;
  const state = target.state;
  if (
    typeof target.ref !== "string" ||
    !REF.test(target.ref) ||
    typeof target.kind !== "string" ||
    !KINDS.includes(target.kind) ||
    typeof target.label !== "string" ||
    typeof target.human !== "boolean" ||
    !(typeof state === "boolean" || state === "unknown" || state === "")
  )
    return null;
  const parsed: Target = {
    ref: target.ref,
    kind: target.kind,
    label: target.label,
    human: target.human,
    state,
  };
  if (target.expanded !== undefined) {
    if (target.expanded !== "true" && target.expanded !== "false") return null;
    parsed.expanded = target.expanded;
  }
  if (target.clickMatch !== undefined) {
    const match = target.clickMatch as Partial<
      NonNullable<Target["clickMatch"]>
    > | null;
    if (
      !match ||
      typeof match.key !== "string" ||
      match.key.length === 0 ||
      match.key.length > 8192 ||
      typeof match.names !== "number" ||
      !Number.isSafeInteger(match.names) ||
      match.names < 1
    )
      return null;
    parsed.clickMatch = { key: match.key, names: match.names };
  }
  if (target.rows === undefined) return parsed;
  if (
    !Array.isArray(target.rows) ||
    !target.rows.every(
      (row) =>
        Array.isArray(row) &&
        row.length === 4 &&
        typeof row[0] === "string" &&
        typeof row[1] === "string" &&
        typeof row[2] === "string" &&
        typeof row[3] === "boolean",
    )
  )
    return null;
  return { ...parsed, rows: target.rows as NameRow[] };
}
