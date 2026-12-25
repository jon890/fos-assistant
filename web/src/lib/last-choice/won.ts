/** 화면에 적는 원화 금액이다 */
export function won(value: number): string {
  return `${new Intl.NumberFormat("ko-KR").format(value)}원`;
}
