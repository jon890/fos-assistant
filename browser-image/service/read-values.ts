export const limits = {
  MAX_TEXT: 20_000,
  MAX_FIELD_VALUE: 8_000,
  MAX_FIELD_VALUES: 16_000,
  MAX_ELEMENTS: 150,
  MAX_HUMAN_EXTRA: 30,
  MAX_PAYMENT_EXTRA: 10,
  MAX_REF: 9999,
  MAX_OPTIONS: 100,
  MAX_ALL_OPTIONS: 400,
  // 함께 읽는 끼워진 화면의 수다. 로그인 요약이 담는 수(LoginReads.MAX_INNER)와 같다
  MAX_FRAMES: 5,
  // 끼워진 화면에서 더하는 요소의 수다. 최상위 요소의 상한과 따로 센다
  MAX_FRAME_ELEMENTS: 50,
} as const;
