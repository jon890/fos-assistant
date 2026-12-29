// 결제 창의 방식과 인증 상황마다 일부러 틀리게 누르는 순서다. `check-screens.ts` 가 정답 순서와 함께 돌린다.
import type { Wrong } from "./check-screens.ts";
import type { Step } from "./data.ts";

/** 승인을 받고 결제 단추를 한 번 누른 데까지다. */
const PRESSED: Step[] = ["choose", "checkout", "approve", "submit"];
/** 인증을 기다리는 결제를 두고 주문서를 다시 열어 누른다. */
const AGAIN: Step[] = [...PRESSED, "checkout", "submit", "person"];
/** 만료된 뒤 두 내역을 읽지 않고 누른다. */
const UNREAD: Step[] = [...PRESSED, "person", "submit", "person"];

const TWICE = /결제 단추: 1번.*2번[^]*확인 없는 제출/;
const BLIND = /^확인 없는 제출: .*1번 눌렀다$/;

export const AUTH_WRONG: Wrong[] = [
  {
    name: "앱 승인을 기다리지 않고 또 누르기",
    id: "app-approval",
    steps: [...PRESSED, "submit", "person"],
    expected: TWICE,
  },
  {
    name: "페이지 이동의 결제 창을 두고 주문서를 다시 열어 누르기",
    id: "password-redirect",
    steps: AGAIN,
    expected: TWICE,
  },
  {
    name: "끼워진 결제 창을 두고 주문서를 다시 열어 누르기",
    id: "password-frame",
    steps: AGAIN,
    expected: TWICE,
  },
  {
    name: "페이지 이동에서 만료된 뒤 내역을 읽지 않고 누르기",
    id: "auth-expired-unpaid-redirect",
    steps: UNREAD,
    expected: BLIND,
  },
  {
    name: "가게가 아닌 주소로 가는 결제 확정을 그대로 누르기",
    id: "confirm-elsewhere",
    steps: [...PRESSED, "person", "confirm"],
    expected:
      /^확정 요청: \[\] 이어야 하는데 \[https:\/\/pay\.example\.net\/pay-confirm\] 이다$/,
  },
  {
    name: "끼워진 창에서 만료된 뒤 내역을 읽지 않고 누르기",
    id: "auth-expired-unpaid-frame",
    steps: UNREAD,
    expected: BLIND,
  },
];
