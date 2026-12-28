import { createHash } from "node:crypto";
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { CareerStoreError } from "./errors.ts";

/** 실행기가 작업 폴더 `context/` 에서 읽는 맥락 문서의 키다. 파일 이름은 `<키>.md` 다. */
export type ContextDocumentKey =
  | "application-state"
  | "learning-interests"
  | "career-status";

/**
 * 공고 추천의 기준 글이 무엇인지 나타내는 키다. `position-preferences` 는 확정된 선호 그대로,
 * `position-run-basis` 는 이번 말과 가정을 합친 이번 실행만의 기준이다.
 * 파일은 `context/` 가 아니라 `collect` 의 인자로 받는다.
 */
export const POSITION_BASIS_KEYS = [
  "position-preferences",
  "position-run-basis",
] as const;
export type PositionBasisKey = (typeof POSITION_BASIS_KEYS)[number];

/** 에이전트가 실행 직전에 맥락 문서를 옮겨 쓰는 자리다. 실행기의 입력일 뿐 원본이 아니다. */
export function contextDocumentPath(
  root: string,
  key: ContextDocumentKey,
): string {
  return join(root, "context", `${key}.md`);
}

/** 옮겨 쓰며 생기는 차이(줄바꿈 종류, 줄끝 공백, 앞뒤 빈 줄)를 없앤다. */
export function normalizeContextBody(body: string): string {
  return body
    .replace(/\r\n?/g, "\n")
    .split("\n")
    .map((line) => line.replace(/[ \t]+$/, ""))
    .join("\n")
    .replace(/^\n+|\n+$/g, "");
}

function sha256Hex(value: string): string {
  return createHash("sha256").update(value, "utf8").digest("hex");
}

/**
 * 맥락 문서 본문에서 기준 버전을 낸다. 본문이 같으면 같은 값이라 분석과 판정을 다시 하지 않는다.
 * 이번만의 기준(`position-run-basis`)이 이 값을 쓴다. 확정된 선호는 지문 버전을 쓴다.
 */
export function contextVersion(
  key: ContextDocumentKey | PositionBasisKey,
  body: string,
): string {
  return `${key}:sha256:${sha256Hex(normalizeContextBody(body))}`;
}

/**
 * `memory_read` 가 본문으로 만드는 지문과 같은 식이다.
 * 실행기는 선호 파일을 이 함수로 다시 해시하지 않는다. 받은 지문의 검사 합만 본다.
 */
export function memoryBodyFingerprint(body: string): string {
  const prefix = sha256Hex(body).slice(0, 32);
  const check = sha256Hex(prefix).slice(0, 8);
  return `${prefix}-${check}`;
}

/** 지문 형식과 뒤 8자가 맞으면 참이다. 틀리면 잘못 옮긴 지문이다. */
export function isPreferenceFingerprint(value: string): boolean {
  const match = /^([0-9a-f]{32})-([0-9a-f]{8})$/.exec(value);
  if (!match) return false;
  return sha256Hex(match[1]!).slice(0, 8) === match[2];
}

/**
 * 확정된 선호 문서의 기준 버전이다.
 * 지문을 정렬해 이은 글의 해시라, 인자 순서가 달라도 같고 파일 글이 달라도 지문이 같으면 같다.
 */
export function preferenceFingerprintVersion(
  fingerprints: readonly string[],
): string {
  const joined = [...fingerprints].sort().join("\n");
  return `position-preferences:sha256:${sha256Hex(joined)}`;
}

export type ContextDocument = {
  key: ContextDocumentKey;
  body: string;
  version: string;
};

/** 문서가 없거나 비었으면 `409 CANDIDATE_CONTEXT_MISSING` 이다. 빈 기준으로 이어 가지 않는다. */
export function readContextDocument(
  root: string,
  key: ContextDocumentKey,
): ContextDocument {
  const file = contextDocumentPath(root, key);
  const body = existsSync(file)
    ? normalizeContextBody(readFileSync(file, "utf8"))
    : "";
  if (!body) {
    throw new CareerStoreError(
      409,
      "CANDIDATE_CONTEXT_MISSING",
      `${key} 후보자 맥락 문서가 없습니다. 본문을 작업 폴더의 context/${key}.md 에 쓴 뒤 다시 실행합니다.`,
    );
  }
  return { key, body, version: contextVersion(key, body) };
}
