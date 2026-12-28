import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { contextVersion } from "../context.ts";

/**
 * 커리어 Backend 를 NestJS 로 옮길 때 남긴 HTTP 계약 기록을 저장 모듈에 다시 돌린다.
 * 기록은 고치지 않는다. 기록 뒤에 달라진 계약만 아래 보정으로 반영한다.
 * 기록은 fos-agents 의 커리어 Backend 테스트 자료에서 이 파일 옆으로 옮겼다.
 */
const capturePath = resolve(import.meta.dir, "legacy-contract-cases.json");

export type LegacyRequest = {
  method: string;
  path: string;
  headers: { idempotencyKey: string | null };
  body?: unknown;
};
export type LegacyGiven =
  | { kind: "sql"; label: string; statement: string }
  | {
      kind: "request";
      label: string;
      responseStatus: number;
      request: LegacyRequest;
    };
export type LegacyCase = {
  id: string;
  given: LegacyGiven[];
  request: LegacyRequest;
  response: { status: number; body: unknown; volatileResponsePaths: string[] };
};

export const legacyCases = (
  JSON.parse(readFileSync(capturePath, "utf8")) as { cases: LegacyCase[] }
).cases;

export function legacyCase(id: string): LegacyCase {
  const found = legacyCases.find((entry) => entry.id === id);
  if (!found) throw new Error(`기록에 case 가 없다: ${id}`);
  return found;
}

export const PREFIX = "/api/positions/v1";
export const ANALYSIS_POLICY_PATH = `${PREFIX}/analysis-policy`;
const COLLECTION_PATH = `${PREFIX}/collection-runs`;

/** 기록의 정책에서 이제 없는 칸을 빼고 형식 버전을 올린다. */
export function withoutRemovedPolicyFields(
  policy: Record<string, unknown>,
): Record<string, unknown> {
  const {
    candidateContextVersion: _version,
    prioritySlots: _priority,
    agingSlots: _aging,
    staleAfterDays: _stale,
    ...rest
  } = policy;
  return { ...rest, schemaVersion: 4 };
}

/** 수집 요청의 공고를 모두 목록 순서대로 고른 것으로 본다. */
export function candidateIdsOf(collection: unknown): string[] {
  const { pool } = collection as {
    pool?: { candidates?: Array<{ id: string }> };
  };
  return (pool?.candidates ?? []).map((posting) => posting.id);
}

/** 기록 뒤에 달라진 요청 계약을 반영한다. 정책의 기준 버전과 두 자리 칸을 빼고, 수집 요청에 기준 버전과 볼 공고의 순서를, 회사 근거에 id 를 채운다. */
export function materializeBody(path: string, body: unknown): unknown {
  if (typeof body !== "object" || body === null) return body;
  const copy = structuredClone(body) as Record<string, unknown>;
  if (path === ANALYSIS_POLICY_PATH) return withoutRemovedPolicyFields(copy);
  if (path === COLLECTION_PATH) {
    copy.candidateContextVersion ??= contextVersion(
      "position-preferences",
      "예시 선호 문장",
    );
    copy.candidateOrder ??= candidateIdsOf(copy);
  }
  for (const result of (copy.results as
    | Array<Record<string, unknown>>
    | undefined) ?? []) {
    if (!Array.isArray(result.signals) || !Array.isArray(result.evidence))
      continue;
    const evidence = result.evidence as Array<Record<string, unknown>>;
    evidence.forEach((item, index) => {
      item.id ??= `legacy-evidence-${index + 1}`;
    });
    for (const signal of result.signals as Array<Record<string, unknown>>) {
      signal.evidenceIds ??=
        signal.level === "unknown" ? [] : evidence.map((item) => item.id);
    }
  }
  return copy;
}
