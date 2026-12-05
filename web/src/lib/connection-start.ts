import type { StartUseCase } from "../../packages/shared/src/lib/connection.ts";
import type { SkippedSkill } from "../../packages/shared/src/lib/skipped-skill.ts";

/**
 * 연결 응답에서 연결 완료 안내의 시작 단추와 셸 안내가 쓰는 칸만 옮긴다(docs/features/connectors/career-evidence/design.md 의
 * 「시작 단추」, 「전문 에이전트의 셸」). 옛 Control Plane 은 칸을 내지 않아 null, 거짓, 빈 목록이다. 모양이 틀린 목록은 던진다.
 */
export function safeStartFields(item: Record<string, unknown>): {
  startUseCase: StartUseCase | null;
  needsShell: boolean;
} {
  const start = item.startUseCase;
  const fields =
    start && typeof start === "object"
      ? (start as Record<string, unknown>)
      : {};
  const title = typeof fields.title === "string" ? fields.title.trim() : "";
  const prompt = typeof fields.prompt === "string" ? fields.prompt.trim() : "";
  return {
    // 제목이나 글이 비면 단추를 그리지 않는다.
    startUseCase: title && prompt ? { title, prompt } : null,
    needsShell: item.needsShell === true,
  };
}

/** 설치하지 못한 에이전트용 스킬 목록이다. 없으면 빈 목록이다. */
export function safeSkippedSkills(value: unknown): SkippedSkill[] {
  if (value === null || value === undefined) return [];
  if (!Array.isArray(value)) throw new Error();
  return value.map((entry) => {
    const { name, reasons } = (entry ?? {}) as Record<string, unknown>;
    if (typeof name !== "string" || !Array.isArray(reasons)) throw new Error();
    if (!reasons.every((reason) => typeof reason === "string"))
      throw new Error();
    return { name, reasons: reasons as string[] };
  });
}
