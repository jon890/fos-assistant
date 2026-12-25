// 서명한 요청만 받고 열쇠를 밖에 남기지 않는지 확인한다.

/** 열쇠 글이 출력에 있는지 본다. base64 와 hex 둘 다 찾는다. */
export function leaksKey(text: string, key: Buffer): boolean {
  return (
    text.includes(key.toString("base64")) || text.includes(key.toString("hex"))
  );
}
