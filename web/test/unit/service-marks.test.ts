import assert from "node:assert/strict";
import { test } from "node:test";
import {
  NEUTRAL_MARK,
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

test("간편 로그인 제공자도 서버가 준 도메인으로 찾고, Apple 도 로고 색을 얻는다", () => {
  assert.equal(serviceMark("kakao.com", "카카오").letter, "K");
  const apple = serviceMark("apple.com", "Apple");
  assert.equal(apple.letter, "A");
  assert.equal(apple.color, "#000000");
});

test("도메인이 없으면 이름으로 찾지 않고 이름의 첫 글자와 테마 색이다", () => {
  const mark = serviceMark(null, "카카오");
  assert.equal(mark.letter, "카");
  assert.equal(mark.color, "var(--primary)");
  assert.equal(serviceMark(undefined, "google").letter, "G");
  assert.equal(serviceMark(undefined, "google").color, "var(--primary)");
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

test("사이트가 있는데 표에 없으면 이름이 같아도 정해 둔 서비스의 색을 쓰지 않는다", () => {
  const mark = serviceMark("naver-login.example", "네이버");
  assert.equal(mark.color, "var(--primary)");
  assert.equal(mark.letter, "네");
});

test("밝은 서비스 색은 흰 칸에서 보이는 초점 색을 따로 쓴다", () => {
  assert.equal(
    serviceMarkVars(serviceMark("kakao.com", ""))["--mark-ring"],
    "#C9B400",
  );
  assert.equal(
    serviceMarkVars(serviceMark("naver.com", ""))["--mark-ring"],
    "#03A94D",
  );
  assert.equal(
    serviceMarkVars(serviceMark("linkedin.com", ""))["--mark-ring"],
    "#0A66C2",
  );
});

test("읽기 전 표시는 글자 없는 중립 색이다", () => {
  assert.equal(NEUTRAL_MARK.letter, "");
  assert.equal(NEUTRAL_MARK.color, "var(--muted)");
});

test("원티드 로그인 주소와 서비스 주소는 같은 색과 글자를 쓰고 비슷한 주소는 제외한다", () => {
  const mark = serviceMark("wanted.jobs", "원티드");
  assert.deepEqual(serviceMark("wanted.co.kr", "원티드"), mark);
  assert.notEqual(
    serviceMark("wanted.co.kr.example.com", "원티드").color,
    mark.color,
  );
});
