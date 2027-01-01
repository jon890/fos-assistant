import { sourceCommit } from "@fos/shared/lib/source-commit.ts";

/** 응답한 두 빌드의 커밋이다. 둘 다 배포된 전체의 상태를 뜻하지 않는다. */
export type BuildRevisionView = {
  webSourceCommit: string | null;
  backendSourceCommit: string | null;
  backendLookup: "SAMPLED" | "FAILED";
};

function buildRevision(value: unknown): BuildRevisionView | null {
  if (typeof value !== "object" || value === null) return null;
  const body = value as Partial<BuildRevisionView>;
  const web = sourceCommit(body.webSourceCommit);
  const backend = sourceCommit(body.backendSourceCommit);
  const lookup = body.backendLookup;
  if (
    web === undefined ||
    backend === undefined ||
    (lookup !== "SAMPLED" && lookup !== "FAILED") ||
    (lookup === "FAILED" && backend !== null)
  )
    return null;
  return {
    webSourceCommit: web,
    backendSourceCommit: backend,
    backendLookup: lookup,
  };
}

/** 이전 조회의 결과를 쓰지 않는다. 오류의 원문과 본문에 섞인 값은 화면에 보이지 않는다. */
export async function readBuildRevision(): Promise<BuildRevisionView | null> {
  try {
    const response = await fetch("/api/admin/build-revision", {
      cache: "no-store",
    });
    return response.ok ? buildRevision(await response.json()) : null;
  } catch {
    return null;
  }
}
