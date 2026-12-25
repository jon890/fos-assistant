// 서비스만 죽었다 다시 떠도 브라우저가 그대로인지 확인한다.

/** 앞 목록의 탭이 모두 같은 번호와 주소로 뒤 목록에 남아 있는지 본다. */
export function tabsKept(
  before: { id: string; url: string }[],
  after: { id: string; url: string }[],
): boolean {
  return before.every((tab) =>
    after.some((item) => item.id === tab.id && item.url === tab.url),
  );
}
