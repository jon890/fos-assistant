// 회귀 실행기가 까닭을 알리고 멈추는 오류다. 진입점은 이 오류의 글에 사용법을 붙여 보인다.
export class RegressError extends Error {}

export const firstLine = (error: unknown) =>
  (error as Error).message.split("\n")[0];
