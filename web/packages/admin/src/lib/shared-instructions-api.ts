import type { components, paths } from "@fos/shared/contracts/control-plane";

export type InstructionScopeCode =
  paths["/api/v1/admin/shared-instructions/preview"]["get"]["parameters"]["query"]["scope"];

/** 실행 종류의 화면 이름이다. 순서는 Control Plane 의 `InstructionScope` 선언 순서다. */
export const PREVIEW_SCOPES: { code: InstructionScopeCode; label: string }[] = [
  { code: "CONVERSATION", label: "대화 실행" },
  { code: "SCHEDULED", label: "예약 작업 실행" },
  { code: "PROACTIVE", label: "먼저 살펴보기 실행" },
];

export type SharedInstructionPreview = components["schemas"]["PreviewView"];

/** DB 로 옮긴 절의 첫 버전과, 배포가 바꾼 버전의 까닭이다. */
const DEPLOY_REASON_LABELS: Record<string, string> = {
  SEED: "첫 채우기",
  CHANGE: "배포로 바뀜",
};

/** 마지막으로 고친 사람이다. 배포가 바꾼 버전, 지운 사용자, 고친 적 없음을 나눈다. */
export function savedByLabel(
  name: string | null,
  savedAt: string | null,
  reason: string | null,
): string {
  const deployed = reason === null ? undefined : DEPLOY_REASON_LABELS[reason];
  if (deployed) return deployed;
  if (savedAt === null) return "-";
  return name ?? "지운 사용자";
}

export function fetchSharedInstructionPreview(
  scope: InstructionScopeCode,
): Promise<Response> {
  return fetch(`/api/admin/shared-instructions/preview?scope=${scope}`, {
    cache: "no-store",
  });
}
