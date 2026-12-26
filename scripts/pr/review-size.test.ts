import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import {
  EXCEPTION_TITLE,
  SPLIT_TITLE,
  exceptionReason,
  sizeNote,
  type SizeInput,
} from "./review-size.ts";

const input = (over: Partial<SizeInput> = {}): SizeInput => ({
  size: { large: true, text: "PR 크기: 큼" },
  reason: null,
  first: true,
  full: true,
  said: [],
  ...over,
});

test("PR 본문의 크기 예외 줄에서 까닭을 읽고, 주석과 채우지 않은 틀은 예외로 보지 않는다", () => {
  assert.equal(
    exceptionReason("## 결정\r\n- 크기 예외: 한 번에 옮겨야 한다\r\n"),
    "한 번에 옮겨야 한다",
  );
  assert.equal(exceptionReason("`크기 예외: 이동뿐이다`"), "이동뿐이다");
  for (const body of [
    "",
    "크기 예외:",
    "크기 예외:\n다음 줄",
    "크기 예외: <까닭>",
    "<!-- 크기 예외: 주석 안 -->",
    "본문에 크기 예외: 줄을 적으라고 안내한다",
  ])
    assert.equal(exceptionReason(body), null, body);
});

test("큰 PR 은 나누기를 제안하게 하고, 예외 줄이 있으면 까닭만 확인하게 한다", () => {
  const split = sizeNote(input());
  assert.match(split, new RegExp(`나누기 제안. 제목은 "${SPLIT_TITLE}"`));
  assert.match(split, /PR 크기: 큼/);
  const exception = sizeNote(input({ reason: "한 번에 옮긴다" }));
  assert.match(exception, new RegExp(`예외 확인. 제목은 "${EXCEPTION_TITLE}"`));
  assert.match(exception, /한 번에 옮긴다/);
  assert.doesNotMatch(exception, /나누기 제안/);
});

test("보통인 PR 과 크기를 재지 못한 PR 에는 크기 지적을 올리지 않게 한다", () => {
  const normal = { large: false, text: "PR 크기: 보통" };
  assert.match(sizeNote(input({ size: normal })), /올리지 않는다/);
  assert.match(
    sizeNote(input({ size: null })),
    /크기를 재지 못했다.*나머지 리뷰를 끝까지 한다/,
  );
});

test("크기 지적은 첫 부분만 올리고, 새 변경만 보는 리뷰에서 되풀이하지 않는다", () => {
  assert.match(sizeNote(input({ first: false })), /올리지 않는다/);
  const said = [`### 개선 제안\n${SPLIT_TITLE}`];
  assert.match(sizeNote(input({ full: false, said })), /이미 올렸다/);
  assert.match(sizeNote(input({ full: true, said })), /나누기 제안/);
  assert.match(sizeNote(input({ full: false })), /나누기 제안/);
  // 나누기를 제안한 뒤 예외 줄이 생기면 그 까닭은 한 번 확인한다.
  assert.match(
    sizeNote(input({ full: false, said, reason: "까닭" })),
    /예외 확인/,
  );
});

test("지시문이 크기 입력의 이름과 두 가지 할 일을 안다", () => {
  const prompt = readFileSync(".github/prompts/claude-review.md", "utf8");
  for (const word of ["`size.md`", "- 나누기 제안:", "- 예외 확인:"])
    assert.ok(prompt.includes(word), word);
});
