// 요소를 누르면 무엇이 되는지 가린다. 쓰기가 아닌 누르기와 읽으려고 누를 수 있는 요소를 정한다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pagePress = ({
  authentication,
  purchaseAssigned,
  keypad,
  locked,
  readableAddress,
  parts,
  traits,
  secret,
  heading,
  payment,
}) => {
  const { dom, visible } = parts;
  const {
    submitSelector,
    kindOf,
    labelOf,
    formAction,
    searchInput,
    roleOf,
    withoutHash,
    submitsForm,
  } = traits;
  const { protectedTarget, choosable, usable } = secret;
  const { transferArea, paymentArea } = heading;
  const { orderHeading, paymentScreen } = payment;

  // 요소 수 상한 뒤에 구매 준비 단추의 자리를 남길 때만 보는 이름이다. 사람 몫은 정하지 않는다(사용자 결정 2026-12-15)
  const PURCHASE_HINT = /구매|주문|buy|purchase|checkout/i;
  // 쓰기가 아닌 누르기인가. 켜고 끄는 요소, 눌림 표시 단추, 선택지·탭 모양, aria-expanded 링크, 사람 몫, 꺼진 요소, 제출 단추는 늘 쓰기다
  const freeOf = (el, kind, row) => {
    const role = roleOf(el);
    if (
      row.human_only ||
      row.disabled ||
      row.toggle ||
      dom.has(el, "aria-pressed") ||
      role === "option" ||
      role === "tab"
    )
      return false;
    if (submitsForm(el)) return false;
    if (kind === "link") {
      return (
        !el.hasAttribute("aria-expanded") &&
        /^https?:$/.test(el.protocol || "") &&
        withoutHash(el.href) !== withoutHash(location.href) &&
        readableAddress(el.href)
      );
    }
    // 결제 화면의 펼치기 단추도 쓰기로 본다. 읽기만 하는 범위가 돈이 나가는 단추를 누르지 않게 하는 구조 경계다
    return (
      kind === "button" &&
      !paymentScreen &&
      (dom.has(el, "aria-expanded") || dom.tag(el).toLowerCase() === "summary")
    );
  };
  // 기존 결제 확정과 금융 거래는 일반 주문 준비로 열지 않는다.
  const reserved =
    /결제|송금|이체|매수|매도|주식|매매|충전|주문\s*(확정|제출)|\bpay(?:ment|now)?\b|place\s*order|\bsell\b|\btrade\b/i;
  const effectOf = (el, row) => {
    const guarded = protectedTarget(el);
    // 로그인의 인증 화면에서는 비서가 단추를 누른다. 구매를 맡긴 탭의 인증 화면과 보안 키패드가 뜬 화면은 사람이 한다.
    // 구매를 맡긴 탭에서는 locked 가 주문서와 결제 화면을 치지 않으므로 풀기 전에 다시 본다
    const human = authentication && (purchaseAssigned || keypad.size > 0);
    const opened = () =>
      (choosable(el) || (!human && usable(el))) && !orderScreen();
    if (locked || (guarded && !opened())) return "locked";
    // 비밀번호 칸과 한 양식인 칸과 단추는 모양과 상관없이 쓰기다. 읽기만 하는 범위에서는 누르지 않는다
    if (guarded) return "blocked";
    if (
      row.human_only ||
      row.disabled ||
      row.readonly ||
      row.toggle ||
      dom.has(el, "formaction") ||
      dom.has(el, "formmethod") ||
      dom.has(el, "formtarget")
    )
      return "blocked";
    const form = dom.get(el, "form");
    const tag = dom.tag(el).toLowerCase();
    const search = searchInput(form);
    // 읽기 전용 누르기의 범위는 서버가 정한다. 승인한 양식은 이 분류로 권한을 넓히지 않는다.
    const kindOfEffect = () => {
      if (row.free_click && !form && tag === "button") return "expand";
      if (dom.has(el, "onclick")) return "blocked";
      if (tag === "a" && row.free_click && !el.hasAttribute("download"))
        return "link";
      if (tag === "summary" && dom.parent(el)?.tagName === "DETAILS")
        return "details";
      if (search && search === el) return "query";
      if (search && dom.get(el, "type") === "submit") return "search";
      if (tag === "select" && !el.multiple) return "option";
      if (tag === "input" && el.type === "number") return "quantity";
      return "blocked";
    };
    const type = kindOfEffect();
    if (type === "blocked") return type;
    const proof = JSON.stringify([
      tag,
      roleOf(el),
      dom.get(el, "type"),
      dom.get(el, "name"),
      dom.id(el),
      dom.get(el, "href"),
      form && dom.get(form, "method"),
      form && formAction(form),
      form && dom.get(form, "target"),
      search?.name,
    ]);
    return proof.length > 2048 ? "blocked" : type + ":" + proof;
  };
  // 구매를 맡긴 탭에서는 paymentScreen 이 주문서와 결제 화면을 치지 않으므로, 맡긴 여부와 상관없이 다시 본다
  // 화면을 한 번 읽을 때 처음 한 번만 계산한다
  let ordering;
  const orderScreen = () =>
    (ordering ??=
      paymentScreen ||
      paymentArea ||
      transferArea ||
      orderHeading ||
      Array.from(document.querySelectorAll(submitSelector)).some(
        (el) =>
          visible(el) &&
          /(?:결제하기|결제확정|주문확정|주문제출|주문하기|paynow|placeorder|confirmpayment)$|^결제$/i.test(
            labelOf(el, kindOf(el))
              .replace(/\s/g, "")
              .replace(
                /(?:총|합계)?(?:[₩￦][\d,.]+|[\d,.]+(?:원|KRW|만원|천원))/gi,
                "",
              ),
          ),
      ));

  return {
    PURCHASE_HINT,
    reserved,
    freeOf,
    effectOf,
    orderScreen,
  };
};
