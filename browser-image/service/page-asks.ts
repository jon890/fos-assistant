// 비밀번호나 인증번호를 묻는 화면인지 글과 단추로 알아본다. 입력 칸의 값을 비서에게 주지 않는 데만 쓴다.
// 화면을 잠그거나 누르기를 막는 데 쓰지 않는다. 그 판단은 비서가 한다(결제 넘기기 설계 DECISION51).
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageAsks = ({ parts, traits }) => {
  const { dom, visible } = parts;
  const { kindOf, labelOf } = traits;

  // 비밀번호나 인증번호를 넣으라거나 앱에서 승인하라는 글이다. 잘못 맞으면 칸의 값을 읽지 못할 뿐이라 넓게 본다
  const ASKS =
    /비밀\s*번호|결제\s*암호|암호\s*입력|핀\s*번호|\bpin\b|인증\s*번호|인증\s*코드|보안\s*(?:코드|키패드|카드)|카드\s*번호|\bcvc\b|\bcvv\b|\botp\b|passcode|verification code|security code/i;
  const APPROVES = /(?:인증|앱).*승인/;
  const approves = (text) => APPROVES.test((text || "").replace(/\s+/g, " "));
  const asks = (text) =>
    ASKS.test((text || "").replace(/\s+/g, " ")) || approves(text);

  const TITLE =
    "h1,h2,h3,h4,h5,h6,legend,[role=heading],[role=group][aria-label],fieldset[aria-label]";
  const DIALOG = "dialog,[role=dialog],[role=alertdialog],[aria-modal=true]";
  // 화면의 제목과 뜬 창, 제출 단추의 글, 앱 승인을 말하는 칸의 이름이 있는가.
  // 비밀번호나 인증번호 칸이 보이는 화면은 page-values.ts 가 따로 가린다
  const titled = () =>
    asks(document.title) ||
    Array.from(document.querySelectorAll(`${TITLE},${DIALOG}`)).some(
      (el) =>
        (asks(dom.attr(el, "aria-label")) || asks(dom.text(el))) && visible(el),
    ) ||
    Array.from(document.querySelectorAll("input,select,textarea")).some(
      (el) =>
        (approves(parts.fieldName(el)) ||
          (["submit", "button", "reset"].includes(el.type) &&
            asks(el.value))) &&
        visible(el),
    );

  // 단추의 이름이다. 그림과 안쪽 요소에만 붙은 이름도 모은다
  const nameOf = (el) =>
    [
      labelOf(el, kindOf(el)),
      dom.attr(el, "title"),
      ...(dom.attr(el, "aria-labelledby") || "")
        .split(/\s+/)
        .map((id) => id && document.getElementById(id)?.textContent),
      ...Array.from(
        dom.all(el, "[alt],[aria-label],[title],title"),
        (inner) =>
          dom.attr(inner, "alt") ||
          dom.attr(inner, "aria-label") ||
          dom.attr(inner, "title") ||
          inner.textContent,
      ),
    ].find((name) => name?.trim()) || "";
  // page-keypad.ts 가 보지 못하는 키패드다. 0 부터 9 까지가 "숫자 1" 처럼 다른 말과 함께 하나씩 이름에 들었거나,
  // 높이가 같은 이름 없는 단추가 조상의 깊이와 상관없이 여러 줄로 붙어 있다.
  // 이름이 숫자뿐이거나 "3명" 처럼 단위가 붙은 단추는 인원이나 달력, 쪽 번호, 좌석일 수 있어 page-keypad.ts 의 판단만 따른다
  const COUNTED = /^\d\s*(?:명|인|장|매|개|시|분|일|월|년|회|층|쪽|페이지)$/;
  const otherKeypad = () => {
    const digits = new Set();
    const nameless = new Map();
    for (const el of document.querySelectorAll(
      "button,[role=button],a,input[type=button],input[type=image]",
    )) {
      if (!visible(el)) continue;
      const name = nameOf(el).normalize("NFKC").trim();
      const numbers = name.match(/\d+/g) || [];
      if (
        numbers.length === 1 &&
        numbers[0].length === 1 &&
        name.length > 1 &&
        !COUNTED.test(name) &&
        name.length <= 12
      )
        digits.add(numbers[0]);
      if (name) continue;
      const box = dom.box(el);
      const height = Math.round(box.height);
      nameless.set(height, [...(nameless.get(height) || []), box]);
    }
    if (digits.size === 10) return true;
    return Array.from(nameless.values()).some((boxes) => {
      if (boxes.length < 10) return false;
      if (told()) return true;
      const left = Math.min(...boxes.map((box) => box.left));
      const right = Math.max(...boxes.map((box) => box.right));
      const top = Math.min(...boxes.map((box) => box.top));
      const bottom = Math.max(...boxes.map((box) => box.bottom));
      const area = boxes.reduce((sum, box) => sum + box.width * box.height, 0);
      // 상품마다 하나씩 흩어진 찜 단추는 사이가 넓고, 가로 목록은 한 줄이다
      return (
        bottom - top >= boxes[0].height * 1.3 &&
        (right - left) * (bottom - top) <= area * 4
      );
    });
  };
  // 화면의 글이나 칸이 비밀번호, 인증번호, 키패드를 말하는가. 숨긴 비밀번호 칸도 키패드가 채우는 칸일 수 있다
  const told = () =>
    asks(document.body.innerText) ||
    /키패드/.test(document.body.innerText) ||
    !!document.querySelector("input[type=password]") ||
    Array.from(document.querySelectorAll("[role=textbox]")).some((el) =>
      asks(dom.attr(el, "aria-label")),
    );

  /** 화면이 비밀번호나 인증번호를 묻는가. */
  const asksScreen = () => titled() || otherKeypad();

  /** 이 칸의 이름이나 가장 가까운 글이 비밀번호나 인증번호를 묻는가. */
  const asksNear = (el) => {
    const byIds = (name) =>
      (dom.attr(el, name) || "")
        .split(/\s+/)
        .map((id) => id && document.getElementById(id))
        .map((named) => (named ? dom.text(named) : ""));
    const names = [
      parts.fieldName(el),
      dom.attr(el, "title"),
      ...byIds("aria-labelledby"),
      ...byIds("aria-describedby"),
      ...parts.headings(el),
    ];
    if (names.some(asks)) return true;
    for (let box = dom.parent(el); box; box = dom.parent(box)) {
      const text = parts.plainText(box).trim();
      // 긴 글은 화면 전체의 글이라 이 칸의 이름이 아니다
      if (text) return text.length <= 200 && asks(text);
    }
    return false;
  };

  return { asksScreen, asksNear };
};
