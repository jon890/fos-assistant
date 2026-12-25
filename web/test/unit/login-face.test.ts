import assert from "node:assert/strict";
import { test } from "node:test";
import {
  shownLoginSite,
  workingText,
  type LoginCardState,
} from "../../src/lib/handoff-login.ts";
import { loginFace } from "../../src/lib/login-face.ts";

const PNG = "data:image/png;base64,iVBORw0KGgo=";
const SITE = { site: "wanted.co.kr", siteName: "원티드", provider: null };

test("이름은 공개 이름, 이름표, 등록 도메인 순서로 고르고 도메인은 이름과 따로 준다", () => {
  assert.deepEqual(
    loginFace({ ...SITE, publicSiteName: "Wanted", faviconDataUri: PNG }),
    {
      name: "Wanted",
      domain: "wanted.co.kr",
      address: "Wanted (wanted.co.kr)",
      markSite: "wanted.co.kr",
      favicon: PNG,
    },
  );
  assert.equal(loginFace(SITE).name, "원티드");
  assert.equal(loginFace({ ...SITE, siteName: "" }).name, "wanted.co.kr");
});

test("이름과 도메인이 같으면 도메인을 따로 주지 않는다", () => {
  for (const same of [
    { site: "coupang.com", siteName: "coupang.com" },
    { site: "coupang.com", siteName: "Coupang.com" },
    { site: "coupang.com", siteName: "쿠팡", publicSiteName: "COUPANG.COM" },
  ]) {
    const face = loginFace({ ...same, provider: null });
    assert.equal(face.name, "coupang.com");
    assert.equal(face.domain, null);
    assert.equal(face.address, "coupang.com");
  }
});

test("사이트를 모르면 이름과 도메인이 모두 비어 있다", () => {
  for (const unknown of [null, { site: "", siteName: "", provider: null }]) {
    const face = loginFace(unknown);
    assert.equal(face.name, "");
    assert.equal(face.domain, null);
    assert.equal(face.address, "");
  }
});

test("국제화 도메인은 ASCII 형태로 보인다", () => {
  const face = loginFace({
    site: "쇼핑.한국",
    siteName: "쇼핑.한국",
    provider: null,
  });
  assert.equal(face.name, "xn--hp4bo76a.xn--3e0b707e");
  assert.equal(face.domain, null);
  // 키릴 문자 а 로 쓴 가짜 도메인도 ASCII 로 드러난다
  assert.match(
    loginFace({ ...SITE, site: "k\u0430kao.com" }).domain ?? "",
    /^xn--/,
  );
});

test("다른 주소처럼 보이거나 괄호, 보이지 않는 글자가 든 공개 이름은 건너뛰고 이름표를 쓴다", () => {
  for (const publicSiteName of [
    "kakao.com",
    "카카오 kakao.com 로그인",
    "kakao\u3002com",
    "kakao . com",
    "kakao\uff0ecom",
    "k\u0430kao.com",
    "wanted.co.kr.evil.com",
    "https://wanted",
    "Wanted (kakao)",
    "<b>Wanted</b>",
    "Wa\u0336nted",
    "\u3164",
    "\u202e\u200b ",
  ]) {
    const face = loginFace({ ...SITE, publicSiteName });
    assert.equal(face.name, "원티드", JSON.stringify(publicSiteName));
    assert.equal(face.domain, "wanted.co.kr");
  }
  assert.equal(
    loginFace({ ...SITE, publicSiteName: "Wanted wanted.co.kr" }).name,
    "Wanted wanted.co.kr",
    "자기 도메인을 적은 이름은 쓴다",
  );
});

test("제어 문자와 방향 문자를 지우고 공백을 하나로 줄이며 64 코드 포인트까지만 쓴다", () => {
  assert.equal(
    loginFace({
      ...SITE,
      publicSiteName: "  Wan\u202eted\u0007\n  \u200b커리어 ",
    }).name,
    "Wanted 커리어",
  );
  const long = loginFace({ ...SITE, publicSiteName: "😀".repeat(70) }).name;
  assert.equal(Array.from(long).length, 64);
});

test("제공자 계정 단계는 제공자의 이름, 도메인, 그림, 색을 쓰고, 돌아오면 처음 표시로 돌아온다", () => {
  const before = {
    ...SITE,
    markSite: "wanted.jobs",
    publicSiteName: "Wanted",
    faviconDataUri: PNG,
  };
  const provider = {
    site: "kakao.com",
    siteName: "카카오",
    publicSiteName: "Kakao",
    name: "카카오",
  };
  const first = loginFace(before);
  assert.equal(first.markSite, "wanted.jobs");
  assert.deepEqual(loginFace({ ...before, provider }), {
    name: "Kakao",
    domain: "kakao.com",
    address: "Kakao (kakao.com)",
    markSite: "kakao.com",
    // 제공자의 그림이 없을 때 원래 사이트의 그림을 대신 쓰지 않는다
    favicon: null,
  });
  assert.deepEqual(loginFace({ ...before, provider: null }), first);
  assert.equal(
    workingText({ ...before, provider }, "credentials"),
    "Kakao 로그인 정보를 확인했어요. 로그인해 볼게요.",
  );
});

test("보이는 도메인은 제출할 때 함께 보내는 사이트와 같다", () => {
  const provider = { site: "kakao.com", siteName: "카카오", name: "카카오" };
  for (const state of [
    { ...SITE, provider: null },
    { ...SITE, provider },
  ])
    assert.equal(
      loginFace(state).domain,
      shownLoginSite(state as unknown as LoginCardState),
    );
});
