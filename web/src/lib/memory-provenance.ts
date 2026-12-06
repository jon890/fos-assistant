/**
 * 기억과 문서가 어디서 알게 된 것인지의 표시다. 칸의 뜻은 backend 의 `ProvenanceLink` 가, 붙는 조건은
 * `docs/features/memory/memory/README.md` 의 「출처 표시」 가 갖는다.
 */
export type ProvenanceKind = "EXTERNAL" | "UNATTENDED" | "CLEANUP";

export type ProvenanceMark = {
  kind: ProvenanceKind;
  at: string;
  /** 대화 화면이 여는 대화(기본 대화방)의 공개 식별자다. */
  conversationId?: string | null;
  /** 대화 화면이 없는 지난 대화면 그 실행 기록 화면으로 연다. */
  executionId?: number | null;
};

const LABELS: Record<ProvenanceKind, string> = {
  EXTERNAL: "메일이나 웹을 읽은 대화에서 기억함",
  UNATTENDED: "사람이 묻지 않은 실행에서 기억함",
  CLEANUP: "기억 정리에서 바뀜",
};

const ORDER: ProvenanceKind[] = ["EXTERNAL", "UNATTENDED", "CLEANUP"];

export function provenanceLabel(kind: ProvenanceKind): string {
  return LABELS[kind];
}

/** 줄의 짧은 표시에 보일 종류다. 같은 종류는 한 번만, 정해진 순서로 낸다. 모르는 종류는 뺀다. */
export function provenanceKinds(
  marks: readonly ProvenanceMark[] | null | undefined,
): ProvenanceKind[] {
  const kinds = new Set((marks ?? []).map((mark) => mark.kind));
  return ORDER.filter((kind) => kinds.has(kind));
}

/** 표시의 대화를 여는 화면 주소다. 요청자가 열 수 없는 대화면 null 이다. */
export function provenanceHref(mark: ProvenanceMark): string | null {
  if (mark.conversationId) return `/chat/${mark.conversationId}`;
  if (mark.executionId != null) return `/executions/${mark.executionId}`;
  return null;
}
