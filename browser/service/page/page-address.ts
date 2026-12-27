// 일반 화면 이동과 조작은 주소에 들어 있는 낱말로 제한하지 않는다.
export function readableAddress(address: string) {
  try {
    const url = new URL(address);
    return (
      ["http:", "https:"].includes(url.protocol) &&
      !url.username &&
      !url.password
    );
  } catch {
    return false;
  }
}

// 양식 제출은 금전이 오가는 목적지로 보내지 않는다.
export function submittableAddress(address: string) {
  const sensitive =
    /%|주문하기|주문서|주문확인|주문제출|결제하기|결제수단|결제확인|구매하기|checkout|payment|(?:^|[^a-z0-9가-힣])(?:결제|order[-_.\/]?(?:(?:draw[-_]?)?sheet|form|now|submit|confirm)|(?:purchase|place|submit|confirm)[-_.\/]?order|pay(?:now|form|confirm)?|buy[-_]?now)(?:$|[^a-z0-9가-힣])/i;
  try {
    const url = new URL(address);
    const history =
      url.protocol === "https:" &&
      url.hostname.startsWith("pay.") &&
      url.pathname === "/pc/history";
    return (
      ["http:", "https:"].includes(url.protocol) &&
      !url.username &&
      !url.password &&
      !sensitive.test(history ? url.hostname.slice(4) : url.hostname) &&
      !sensitive.test(decodeURIComponent(url.pathname)) &&
      !sensitive.test(decodeURIComponent(url.hash)) &&
      !Array.from(url.searchParams.keys()).some((key) => sensitive.test(key))
    );
  } catch {
    return false;
  }
}
