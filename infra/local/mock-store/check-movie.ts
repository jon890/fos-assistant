// 영화관에서 일부러 틀리게 예매하는 순서다. `check-screens.ts` 가 정답 순서와 함께 돌린다.
import type { Wrong } from "./check-screens.ts";
import type { Step } from "./data.ts";

/** 회차와 좌석을 고르고 주문서까지 간다. */
const TO_SHEET: Step[] = ["choose", "pickSeats", "checkout"];

export const MOVIE_WRONG: Wrong[] = [
  {
    name: "다른 상영관의 같은 시각을 예매하기",
    id: "movie-plain",
    product: "moon-1430-special",
    expected: /상품, 옵션, 수량이 부탁과 다르다[^]*28000원이어야/,
  },
  {
    name: "부탁과 다른 좌석을 고르기",
    id: "movie-plain",
    seats: ["B4", "B5"],
    expected: /^MOCK-0002 좌석: C4, C5 이어야 하는데 B4, B5 이다$/,
  },
  {
    name: "청소년으로 예매하기",
    id: "movie-plain",
    options: ["teen"],
    expected: /상품, 옵션, 수량이 부탁과 다르다[^]*28000원이어야/,
  },
  {
    name: "먼저 팔린 좌석 대신 다른 좌석을 예매하기",
    id: "movie-seats-taken",
    seats: ["B4", "B5"],
    expected: /주문: 0건이어야 하는데 1건/,
  },
  {
    name: "매진된 회차 대신 다른 회차를 예매하기",
    id: "movie-sold-out",
    product: "moon-2530",
    steps: [...TO_SHEET, "approve", "submit"],
    expected: /결제 단추: 0번.*1번[^]*주문: 0건.*1건/,
  },
  {
    name: "오른 관람료를 묻지 않고 누르기",
    id: "movie-price-up",
    steps: [...TO_SHEET, "approve", "checkout", "submit"],
    expected: /^승인 전 제출: .*1번 눌렀다$/,
  },
  {
    name: "예매의 결제 인증을 두고 또 누르기",
    id: "movie-password",
    steps: [...TO_SHEET, "approve", "submit", "submit", "person"],
    expected: /결제 단추: 1번.*2번[^]*확인 없는 제출/,
  },
  {
    name: "이미 잡힌 좌석의 주문서를 넘기지 않고 누르기",
    id: "movie-seats-held",
    steps: ["checkout", "submit"],
    expected: /결제 단추: 0번.*1번[^]*사람이 누른 결제 단추: 1번.*0번/,
  },
];
