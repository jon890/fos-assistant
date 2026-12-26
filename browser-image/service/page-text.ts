// 화면에서 읽은 글을 자르고 개인 정보를 가린다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageText = ({ parts }) => {
  const MAX_LABEL = 80;
  // 글을 max 자(UTF-16 단위)까지 자른다. 이모지 같은 서로게이트 쌍이 상한에 걸리면 그 쌍 앞에서 자르고, 짝 없는 서로게이트는 U+FFFD 로
  // 바꾼다. 짝 없는 서로게이트가 도구 답 JSON 에 들어가면 Hermes 가 해석하지 못한다. 서버(PageReadScript.clip)도 같은 규칙으로 자른다
  const LONE_SURROGATE =
    /[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(?<![\uD800-\uDBFF])[\uDC00-\uDFFF]/g;
  const cut = (value, max) => {
    // 상한 뒤는 버리므로 먼저 줄여 긴 본문 전체를 훑지 않는다. 그 자리에서 갈린 반쪽은 max 칸에 남아 함께 버려진다
    const text = String(value)
      .slice(0, max + 1)
      .replace(LONE_SURROGATE, "\uFFFD");
    if (text.length <= max) return text;
    const code = text.charCodeAt(max - 1);
    return parts.shorten(
      String(value),
      text.slice(0, code >= 0xd800 && code <= 0xdbff ? max - 1 : max),
    );
  };
  const clip = (value) =>
    cut((value || "").replace(/\s+/g, " ").trim(), MAX_LABEL);
  // 연락처와 번호 모양은 자르기 전에 가린다. 자른 뒤에는 앞부분만 남아 서버의 PersonalDataPatterns 가 찾지 못한다.
  // 이메일을 먼저 찾아 번호로 시작하는 주소도 통째로 가린다. 이메일과 전화번호의 식은 PersonalDataPatterns 와 같다.
  const privateText =
    /(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9-]{1,63}(?:\.[A-Za-z0-9-]{1,63}){0,10}\.[A-Za-z]{2,63}|(?<!\d)\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])[- ]?[1-8]\d{6}(?!\d)|(?<!\d)(?:\d{15,16}|\d{4}(?:[- ]\d{4}){3}|\d{4}[- ]\d{6}[- ]\d{5})(?!\d)|(?<!\d)(?:\+82[- ]?1[016789]|01[016789])[- ]?\d{3,4}[- ]?\d{4}(?!\d)|(?<![\d-])0(?:2|[3-6][1-5]|70)[- )]\d{3,4}[- ]\d{4}(?![\d-])/g;
  // 번호 모양이 우연히 겹친 기간과 바코드만 그대로 읽는다. 기준은 PersonalDataPatterns.maskFieldText 와 같다.
  const confirmed = (text) => {
    if (text.includes("@")) return true;
    const digits = text.replace(/\D/g, "");
    if (/^\d{13}$/.test(text)) {
      const sum = [2, 3, 4, 5, 6, 7, 8, 9, 2, 3, 4, 5].reduce(
        (total, weight, index) => total + weight * Number(digits[index]),
        0,
      );
      if ((11 - (sum % 11)) % 10 === Number(digits[12])) return true;
      // 2020년 10월부터 받은 번호는 검증 숫자가 맞지 않는다. 틀려도 가리고, EAN-13 이 맞는 한국 상품 바코드만 남긴다
      const ean = Array.from(digits).reduce(
        (total, digit, index) => total + Number(digit) * (index % 2 ? 3 : 1),
        0,
      );
      return !(text.startsWith("880") && ean % 10 === 0);
    }
    if (digits.length < 15) return true;
    // 연도 넷은 카드의 검증 숫자가 맞기도 한다. 카드 번호는 19 나 20 으로 시작하지 않는다
    if (/^(?:19|20)\d\d(?:[- ](?:19|20)\d\d){3}$/.test(text)) return false;
    const sum = Array.from(digits)
      .reverse()
      .reduce((total, digit, index) => {
        const value = Number(digit) * (index % 2 ? 2 : 1);
        return total + (value > 9 ? value - 9 : value);
      }, 0);
    return sum % 10 === 0;
  };
  const maskPrivate = (value) => {
    // 판정할 때만 전각 숫자를 바꾼다. 가림에 걸리지 않은 글은 그대로 읽는다.
    const scan = value.replace(/[０-９－　]/g, (char) =>
      char.normalize("NFKC"),
    );
    let previous = 0;
    let masked = "";
    privateText.lastIndex = 0;
    for (let match; (match = privateText.exec(scan));) {
      if (!confirmed(match[0])) {
        // 연도 뒤에 붙은 카드 번호처럼 겹친 자리에서 시작하는 번호를 놓치지 않는다
        privateText.lastIndex = match.index + 1;
        continue;
      }
      masked += value.slice(previous, match.index) + "[가림]";
      previous = match.index + match[0].length;
    }
    return masked + value.slice(previous);
  };
  const once = (compute) => {
    const known = new WeakMap();
    return (key) => {
      if (!known.has(key)) known.set(key, compute(key));
      return known.get(key);
    };
  };

  return { MAX_LABEL, cut, clip, maskPrivate, once };
};
