/** 관리자 화면이 하루 한도의 금액을 보이고 입력받는 규칙이다. 서버와는 백만분의 1달러 단위로 주고받는다. */

const MICROS_PER_CENT = 10_000;
const MICROS_PER_DOLLAR = 1_000_000;

/** 1센트가 안 되는 금액은 쓰지 않은 것으로 읽히지 않게 따로 적는다. */
export function formatDollars(micros: number): string {
  if (micros > 0 && micros < MICROS_PER_CENT) return "$0.01 미만";
  return `$${(micros / MICROS_PER_DOLLAR).toLocaleString("en-US", {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  })}`;
}

/** 저장된 한도를 입력칸에 채울 글자로 바꾼다. */
export function dollarInputOf(micros: number): string {
  return String(micros / MICROS_PER_DOLLAR);
}

/**
 * 입력한 달러를 백만분의 1달러로 바꾼다. 0 이상이고 센트까지만 적은 금액이 아니면 null 이다.
 *
 * <p>정수부를 아홉 자리로 막아 바꾼 값이 안전한 정수 안에 든다.
 */
export function parseDollars(text: string): number | null {
  const trimmed = text.trim();
  if (!/^\d{1,9}(\.\d{1,2})?$/.test(trimmed)) return null;
  return Math.round(Number(trimmed) * 100) * MICROS_PER_CENT;
}
