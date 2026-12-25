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
  // 끼워진 화면에서 더하는 요소의 수다. 최상위 요소의 상한과 따로 센다
  MAX_FRAME_ELEMENTS: 50,
} as const;

/** 이어 읽을 수 있는 화면 글 전체의 길이다. 한 번에는 MAX_TEXT 까지만 주므로 서버는 이 값을 모른다. */
export const MAX_WHOLE_TEXT = 200_000;
