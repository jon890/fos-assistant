// 이미지 검사의 출력이다. 한 줄이 JSON 하나다.

export function emit(value: unknown): void {
  console.log(JSON.stringify(value));
}
