/** 관리자 「공통 지침」 화면이 주고받는 모양과 서버 라우트 호출이다. 칸의 뜻은 `docs/features/admin/shared-instructions/design.md` 의 「관리자 API」 가 갖는다. */

/** 절 열쇠의 형식이다. 서버 라우트가 경로에 넣기 전에 본다. 모르는 열쇠의 404 는 Control Plane 이 낸다. */
export const SECTION_KEY = /^[A-Z_]{1,32}$/;

export type InstructionScopeCode = "CONVERSATION" | "SCHEDULED" | "PROACTIVE";

/** 실행 종류의 화면 이름이다. 순서는 Control Plane 의 `InstructionScope` 선언 순서다. */
export const PREVIEW_SCOPES: { code: InstructionScopeCode; label: string }[] = [
  { code: "CONVERSATION", label: "대화 실행" },
  { code: "SCHEDULED", label: "예약 작업 실행" },
  { code: "PROACTIVE", label: "먼저 살펴보기 실행" },
];

export type SharedInstructionState = "DEFAULT" | "MODIFIED" | "DEFAULT_CHANGED";

/** 이력의 버전 하나다. `body` 가 null 이면 기본값으로 되돌린 버전이다. */
export type SharedInstructionVersion = {
  revision: number;
  body: string | null;
  savedByName: string | null;
  savedAt: string | null;
  restoredFrom: number | null;
  reason: string | null;
};

/**
 * 절 하나다. `baseDefault` 는 기본값이 바뀐 절에만 있다. `versions` 는 한 절 읽기와 쓰기 응답에만 있다.
 * `qualityBundles` 는 그 절과 짝인 품질 묶음 id 다.
 */
export type SharedInstruction = {
  key: string;
  title: string;
  scopes: InstructionScopeCode[];
  warning: string | null;
  body: string;
  defaultBody: string;
  state: SharedInstructionState;
  revision: number;
  baseDefault: string | null;
  lastSavedByName: string | null;
  lastSavedAt: string | null;
  lastReason: string | null;
  qualityBundles: string[];
  versions?: SharedInstructionVersion[];
};

export type SharedInstructionPreview = { text: string; chars: number };

/** 사람이 아닌 쓰기의 까닭이다. 지금은 배포로 고친 글이 새 기본값과 같아진 것 하나다. */
export const DEFAULT_CAUGHT_UP = "DEFAULT_CAUGHT_UP";

const STATE_LABELS: Record<SharedInstructionState, string> = {
  DEFAULT: "기본값",
  MODIFIED: "고침",
  DEFAULT_CHANGED: "기본값이 바뀜",
};

export function stateLabel(state: SharedInstructionState): string {
  return STATE_LABELS[state];
}

/** 넣는 실행의 문구다. 스펙 REQ8 의 셋(모든 실행, 대화 실행, 대화와 예약 작업 실행)을 먼저 맞춘다. */
export function scopeLabel(scopes: InstructionScopeCode[]): string {
  const has = (code: InstructionScopeCode) => scopes.includes(code);
  if (PREVIEW_SCOPES.every((scope) => has(scope.code))) return "모든 실행";
  if (scopes.length === 1 && has("CONVERSATION")) return "대화 실행";
  if (scopes.length === 2 && has("CONVERSATION") && has("SCHEDULED"))
    return "대화와 예약 작업 실행";
  return PREVIEW_SCOPES.filter((scope) => has(scope.code))
    .map((scope) => scope.label)
    .join("와 ");
}

/** 마지막으로 고친 사람이다. 배포가 바꾼 버전, 지운 사용자, 고친 적 없음을 나눈다. */
export function savedByLabel(
  name: string | null,
  savedAt: string | null,
  reason: string | null,
): string {
  if (reason === DEFAULT_CAUGHT_UP) return "배포로 기본값과 같아짐";
  if (savedAt === null) return "-";
  return name ?? "지운 사용자";
}

const BASE = "/api/admin/shared-instructions";

function write(path: string, method: string, body: unknown): Promise<Response> {
  return fetch(path, {
    method,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

export function fetchSharedInstructions(): Promise<Response> {
  return fetch(BASE, { cache: "no-store" });
}

export function fetchSharedInstruction(key: string): Promise<Response> {
  return fetch(`${BASE}/${key}`, { cache: "no-store" });
}

/** `revision` 은 화면이 읽은 그 절의 쓰기 번호다. 그 사이 다른 저장이 있었으면 409 다. */
export function saveSharedInstruction(
  key: string,
  body: string,
  revision: number,
): Promise<Response> {
  return write(`${BASE}/${key}`, "PUT", { body, revision });
}

/** `toRevision` 이 null 이면 기본값으로 되돌린다. */
export function restoreSharedInstruction(
  key: string,
  toRevision: number | null,
  revision: number,
): Promise<Response> {
  return write(`${BASE}/${key}/restore`, "POST", { toRevision, revision });
}

export function changeSharedInstructionDefault(
  key: string,
  action: "ADOPT" | "KEEP",
  revision: number,
): Promise<Response> {
  return write(`${BASE}/${key}/default-change`, "POST", { action, revision });
}

export function fetchSharedInstructionPreview(
  scope: InstructionScopeCode,
): Promise<Response> {
  return fetch(`${BASE}/preview?scope=${scope}`, { cache: "no-store" });
}
