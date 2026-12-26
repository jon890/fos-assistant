// 비밀 칸과 그 옆의 키패드를 잠그고, 인증 화면을 알아본다. 비밀 칸이 든 양식은 구매를 맡긴 탭, 결제 조작, 키패드가 있는 화면에서만 통째로 잠근다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageSecret = ({
  purchaseAssigned,
  submittableAddress,
  parts,
  traits,
  keypad,
}) => {
  const { dom, visible } = parts;
  const { keySelector, kindOf, labelOf, formAction, reasonOf, lockReasonOf } =
    traits;

  const protectedGroups = new Set();
  // 비밀번호나 인증번호 칸이 든 양식과 form 없이 그 옆에 놓은 단추다. 로그인 화면에서는 비서가 이 안의 단추와 체크 칸을 누른다.
  const secretForms = new Set();
  let padded = false;
  // 비밀 칸이나 양식 옆에 별도로 뜬 키패드는 숫자와 확인 단추를 한 묶음으로 잠근다.
  const protectKeypad = (area) => {
    if (!area || dom.matches(area, "main,nav,article,aside,[role=navigation]"))
      return;
    const keys = dom.matches(area, keySelector)
      ? [area]
      : Array.from(dom.all(area, keySelector)).filter(
          (key) => !dom.closest(key, "nav,[role=navigation]") && visible(key),
        );
    // 이름 없는 단추 하나만으로는 키패드로 보지 않는다.
    const names = keys.map((key) => labelOf(key, "button"));
    if (
      names.some((name) => /^[0-9]$/.test(name)) ||
      names.filter((name) => !name).length > 1
    ) {
      padded = true;
      for (const key of keys) protectedGroups.add(key);
    }
  };
  let hasSecret = false;
  for (const field of document.querySelectorAll("input,select,textarea")) {
    const kind = kindOf(field);
    if (
      kind === "button" ||
      !visible(field) ||
      reasonOf(field, kind, labelOf(field, kind)) !== "secret"
    )
      continue;
    hasSecret = true;
    if (!lockReasonOf(field, kind, labelOf(field, kind))) continue;
    const form = field.form || field.closest("[role=form],fieldset");
    protectedGroups.add(field);
    // 카드 칸이 든 양식은 결제 화면으로 읽히지 않아도 통째로 잠근다
    const held = parts.loginSecret(field, labelOf(field, kind))
      ? secretForms
      : protectedGroups;
    if (form) held.add(form);
    // 비밀 칸이나 양식 하나를 감싼 껍데기를 지나 이웃한 묶음까지만 본다.
    let anchor = form || field;
    for (
      let wrap = dom.parent(anchor);
      wrap &&
      dom.matches(wrap, "label,div,span,section") &&
      wrap.childElementCount === 1;
      wrap = dom.parent(wrap)
    )
      anchor = wrap;
    // form 없이 비밀 칸과 단추를 나란히 놓은 로그인 상자도 있다.
    const next = dom.next(anchor);
    if (!form && next && dom.matches(next, keySelector)) held.add(next);
    protectKeypad(dom.previous(anchor));
    protectKeypad(next);
  }
  // 양식에서 멀리 떨어진 본문 끝은 별도로 뜬 레이어만 본다. 게시판의 쪽 번호는 키패드가 아니다.
  const overlay = document.body?.lastElementChild;
  if (
    hasSecret &&
    overlay &&
    (dom.matches(overlay, "dialog,[role=dialog],[aria-modal=true],[popover]") ||
      getComputedStyle(overlay).position === "fixed") &&
    !dom.one(
      overlay,
      "main,article,form,input:not([type=button],[type=submit]),textarea,select",
    )
  ) {
    protectKeypad(overlay);
  }
  // 스크립트로 처리하는 양식에는 웹 목적지가 없다. 실제로 이동할 때에는 서비스가 다시 검사한다.
  const protectedAction = (address) =>
    /^https?:/i.test(address) && !submittableAddress(address);
  // whole 이면 비밀 칸이 든 양식을 통째로 잠근다. 결제 조작은 화면과 관계없이 그렇게 본다.
  const protectedTarget = (el, confirming = false, payment = false) => {
    const whole = payment || purchaseAssigned || padded || keypad.size > 0;
    const held = (area) =>
      protectedGroups.has(area) || (whole && secretForms.has(area));
    const form = dom.get(el, "form");
    if (
      form &&
      ((!confirming &&
        (protectedAction(formAction(form)) ||
          (dom.has(el, "formaction") && protectedAction(el.formAction)))) ||
        held(form))
    )
      return true;
    for (
      let area = el;
      area && area !== document.body;
      area = dom.parent(area)
    ) {
      if (held(area)) return true;
    }
    return false;
  };

  return { hasSecret, protectedTarget };
};

export const pageAuthentication = ({ parts, traits }) => {
  const { dom, visible } = parts;
  const { kindOf, labelOf } = traits;

  const AUTHENTICATION =
    /결제\s*(비밀\s*번호|암호)|인증\s*(번호|코드)|일회용\s*비밀\s*번호|\bOTP\b|(?:앱|간편\s*인증).{0,16}승인|verification code/i;
  // 인증 화면으로 본 규칙의 이름이다. 막은 까닭을 알릴 때도 쓴다
  const authenticationRules = new Set();
  for (const element of document.querySelectorAll(
    "input,textarea,h1,h2,h3,legend,[role=heading],[role=dialog]",
  )) {
    if (!visible(element)) continue;
    if (element.autocomplete === "one-time-code") {
      authenticationRules.add("one_time_code");
      continue;
    }
    if (!AUTHENTICATION.test(labelOf(element, kindOf(element)))) continue;
    if (dom.matches(element, "input,textarea"))
      authenticationRules.add("field");
    else if (dom.matches(element, "[role=dialog]"))
      authenticationRules.add("dialog");
    else authenticationRules.add("heading");
  }
  const authenticationSignal = authenticationRules.size > 0;

  return { authenticationRules, authenticationSignal };
};
