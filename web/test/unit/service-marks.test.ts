import assert from "node:assert/strict";
import { test } from "node:test";
import {
  firstLetter,
  serviceMark,
  serviceMarkVars,
} from "../../src/lib/service-marks.ts";

test("표에 있는 사이트는 사이트로 찾고 서비스 색을 머리 띠에도 쓴다", () => {
  const mark = serviceMark("naver.com", "아무 이름");
  assert.equal(mark.color, "#03C75A");
  assert.equal(mark.band, mark.color);
  assert.equal(mark.bandFg, mark.fg);
  assert.equal(mark.letter, "N");
  assert.equal(mark.outlined, false);
});

test("사이트가 없으면 간편 로그인 이름으로 대소문자를 가리지 않고 찾는다", () => {
  assert.equal(serviceMark(null, "카카오").letter, "K");
  assert.equal(serviceMark(undefined, "google").letter, "G");
  assert.equal(serviceMark("", "LINKEDIN").letter, "in");
});

test("바탕이 흰 서비스는 테두리를 두르고 초점 색은 글자 색이다", () => {
  const mark = serviceMark("google.com", "Google");
  assert.equal(mark.outlined, true);
  assert.equal(serviceMarkVars(mark)["--mark-ring"], mark.letterColor);
});

test("표에 없는 사이트는 테마 토큰과 이름의 첫 글자다", () => {
  const mark = serviceMark("example.com", "example.com");
  assert.equal(mark.color, "var(--primary)");
  assert.equal(mark.band, "var(--primary-soft)");
  assert.equal(mark.letter, "E");
  assert.equal(serviceMark("olive.co.kr", "올리브영").letter, "올");
});

test("첫 글자는 빈 이름이면 물음표이고 앞뒤 빈칸을 건너뛴다", () => {
  assert.equal(firstLetter(""), "?");
  assert.equal(firstLetter("  모모"), "모");
  assert.equal(firstLetter("zeta"), "Z");
});
