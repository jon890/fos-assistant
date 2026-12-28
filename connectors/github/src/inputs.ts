import {
  LABEL_NAME_MAX_CHARS,
  LABELS_MAX,
  PAGE_MAX,
  REF_MAX_CHARS,
  REPO,
  REVIEW_PATH_MAX_CHARS,
  SHORT_TEXT_MAX_CHARS,
  URL_MAX_CHARS,
} from "./constants.ts";
import { GithubError } from "./errors.ts";

const invalid = () => new GithubError("GITHUB_INVALID_INPUT");

export const codePoints = (value: string) => Array.from(value).length;

/** 외부에서 온 글을 글자 수로 자른다. 잘렸는지를 함께 돌려준다. */
export function truncate(value: unknown, limit: number) {
  const text = typeof value === "string" ? value : "";
  const points = Array.from(text);
  return points.length > limit
    ? { text: points.slice(0, limit).join(""), truncated: true }
    : { text, truncated: false };
}

/** 제목과 이름처럼 짧은 외부 글이다. 글이 아니면 빈 글이다. */
/** 안전한 정수면 그 값, 아니면 `fallback` 이다. GitHub 응답의 개수 칸을 믿지 않고 읽는 데 쓴다. */
export const wholeNumber = (value: unknown, fallback: number) =>
  typeof value === "number" && Number.isSafeInteger(value) ? value : fallback;

export const short = (value: unknown, limit = SHORT_TEXT_MAX_CHARS) =>
  truncate(value, limit).text;

/** GitHub 이 준 링크다. `https://` 주소가 아니면 싣지 않는다. */
export const link = (value: unknown) =>
  typeof value === "string" &&
  value.startsWith("https://") &&
  value.length <= URL_MAX_CHARS
    ? value
    : null;

export function repoArg(value: unknown) {
  if (typeof value !== "string") throw invalid();
  const repo = value.trim();
  const name = repo.split("/")[1];
  if (!REPO.test(repo) || name === "." || name === "..") throw invalid();
  return repo;
}

/** 주소에 넣을 수 없는 글자다. 제어 문자는 경로와 ref 에서 모두 거절한다. */
const CONTROL = /\p{Cc}/u;

/**
 * 빗금으로 나눈 이름을 조각마다 주소용으로 바꾼다. 빈 조각과 `.`, `..` 이 있으면 없다.
 * 주소를 풀면서 저장소 밖의 API 로 바뀌지 않게 하려는 것이다.
 */
export function encodedPath(value: string) {
  const parts = value.split("/");
  if (parts.some((part) => !part || part === "." || part === ".."))
    return undefined;
  try {
    return parts.map(encodeURIComponent).join("/");
  } catch {
    // 짝이 없는 서로게이트는 주소로 바꿀 수 없다.
    return undefined;
  }
}

/** 저장소 안 파일의 경로다. 사람이 읽을 원문과 주소에 넣을 값을 함께 준다. */
export function filePathArg(value: unknown) {
  if (typeof value !== "string" || CONTROL.test(value)) throw invalid();
  if (codePoints(value) > REVIEW_PATH_MAX_CHARS) throw invalid();
  const encoded = encodedPath(value);
  if (!encoded) throw invalid();
  return { path: value, encoded };
}

/** 읽을 branch, 태그, 커밋이다. 비었으면 기본 branch 다. */
export function refArg(value: unknown) {
  if (typeof value !== "string" || CONTROL.test(value)) throw invalid();
  const ref = value.trim();
  if (codePoints(ref) > REF_MAX_CHARS) throw invalid();
  return ref;
}

export function numberArg(value: unknown) {
  if (!Number.isSafeInteger(value) || (value as number) < 1) throw invalid();
  return value as number;
}

export function pageArg(value: unknown) {
  const page = numberArg(value);
  if (page > PAGE_MAX) throw invalid();
  return page;
}

/** 쓰기 본문이다. 비어 있지 않고 상한 안이어야 한다. 받은 글 그대로 보낸다. */
export function textArg(value: unknown, limit: number, required = true) {
  if (typeof value !== "string") throw invalid();
  if (required && !value.trim()) throw invalid();
  if (codePoints(value) > limit) throw invalid();
  return value;
}

/** 라벨 이름 목록이다. 앞뒤 공백을 빼고 대소문자만 다른 중복을 줄인다. */
export function labelsArg(value: unknown) {
  if (!Array.isArray(value) || value.length > LABELS_MAX) throw invalid();
  const names = new Map<string, string>();
  for (const item of value) {
    if (typeof item !== "string") throw invalid();
    const name = item.trim();
    if (!name || codePoints(name) > LABEL_NAME_MAX_CHARS) throw invalid();
    if (!names.has(name.toLowerCase())) names.set(name.toLowerCase(), name);
  }
  return [...names.values()];
}

/** 제목을 비교하는 모양이다. 앞뒤 공백을 빼고 이어진 공백을 하나로 줄인 뒤 소문자로 바꾼다(spec DECISION7). */
export const normalizeTitle = (value: string) =>
  value.trim().replace(/\s+/g, " ").toLowerCase();
