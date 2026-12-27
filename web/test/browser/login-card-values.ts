/** 로그인 카드의 넘기기와 상태 대역이다. 서버 없는 spec 도 가져오므로 값만 두고 `fixtures.ts` 를 부르지 않는다. */

export const ID = "0190f5b4-0000-7000-8000-0000000000aa";
export const TAB = "ABC123";

export const HANDOFF = {
  handoffId: ID,
  connectorId: "naver-shopping",
  connectorTitle: "네이버 쇼핑",
  need: "LOGIN",
  tab: TAB,
  createdAt: "2026-11-10T00:00:00Z",
};

export const STATE = {
  site: "naver.com",
  siteName: "네이버",
  step: "CREDENTIALS",
  fields: ["username", "password"],
  notice: null,
  tab: TAB,
};
