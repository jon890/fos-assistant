/**
 * 서버 시각이다. 기기 시계가 서버와 어긋나도 선택 카드가 같은 때 닫히게 한다(open-ask-cards 설계 「화면」).
 *
 * <p>서버 응답의 `Date` 머리와 받은 때의 기기 시각의 차이를 기억한다. 머리가 없거나 읽지 못하면 차이를 바꾸지 않는다. 처음 차이는 0이다.
 * `Date` 머리는 초 단위라 1초 안의 오차가 남는다. 하루 기한에는 영향이 없다.
 */

let offsetMs = 0;

/** 응답의 `Date` 머리로 차이를 다시 잰다. `receivedAt` 은 기기 시각이다 */
export function noteServerDate(
  header: string | null,
  receivedAt: number = Date.now(),
): void {
  if (!header) return;
  const server = Date.parse(header);
  if (Number.isNaN(server)) return;
  offsetMs = server - receivedAt;
}

/** 지금의 서버 시각(밀리초)이다 */
export function serverNow(): number {
  return Date.now() + offsetMs;
}
