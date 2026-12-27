// 입력 칸의 값을 요소에 채운다. 값을 주지 않을 칸에는 값이 있는지만 남긴다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageValues = ({
  command,
  limits,
  purchaseAssigned,
  authentication,
  submittableAddress,
  parts,
  text,
  traits,
  press,
  list,
}) => {
  const { dom, visible } = parts;
  const { cut, maskPrivate } = text;
  const { textField, protectedValue, fieldContext } = traits;
  const { orderScreen } = press;
  const { elements, nodes } = list;

  const loginFields = [];
  // 끼워진 화면의 읽기다. 칸의 값은 주지 않고 값이 있는지만 알린다
  const inner = command?.inner === true;
  // 승인한 구매에서 합칠 칸의 이름과 둘레의 짧은 글이다. 비밀 칸인지는 frames.ts 가 보고 응답에는 넣지 않는다
  const namesOf = (el, row) => {
    const { label, context, name, id, autocomplete } = fieldContext(el, row);
    const parent = dom.parent(el);
    const before = dom.get(el, "previousSibling");
    const labels = [dom.previous(el), parent && dom.previous(parent)].filter(
      (each) =>
        each &&
        !dom.matches(each, "input,select,textarea") &&
        !dom.one(each, "input,select,textarea"),
    );
    const around = [
      before?.nodeType === 3 && dom.content(before),
      ...labels.map((each) => dom.text(each)),
    ].map((each) => (each || "").trim());
    return [
      label,
      dom.attr(el, "placeholder") || "",
      dom.attr(el, "title") || "",
      name,
      id,
      autocomplete,
      ...context,
      ...around.filter((each) => each.length <= 40),
    ].filter(Boolean);
  };
  if (command?.fieldValues === true || inner) {
    // 요약이 보지 못하는 끼워진 문서나 shadow DOM 에 입력 칸이 있으면 값은 주지 않는다.
    const uninspected = (root, depth) =>
      Array.from(root.querySelectorAll("*")).some(
        (el) =>
          (dom.matches(el, "iframe,frame") && visible(el)) ||
          (dom.shadow(el) &&
            (depth >= 5 ||
              dom
                .shadow(el)
                .querySelector("input,textarea,select,[contenteditable]") ||
              uninspected(dom.shadow(el), depth + 1))),
      );
    const hardBlocked =
      inner ||
      authentication ||
      orderScreen() ||
      !submittableAddress(location.href) ||
      Array.from(
        document.querySelectorAll(
          "input[type=password],input[autocomplete~='current-password' i]",
        ),
      ).some(visible) ||
      uninspected(document, 0);
    let remaining = limits.MAX_FIELD_VALUES;
    // 라디오는 묶음에서 하나라도 골랐는지 본다
    const answered = (el) => {
      if (el.localName !== "input") {
        const group = dom.closest(el, "[role=radiogroup]");
        return !!group && !!dom.one(group, "[role=radio][aria-checked=true]");
      }
      return (
        el.checked ||
        (el.name !== "" &&
          Array.from(document.getElementsByName(el.name)).some(
            (each) =>
              each.type === "radio" && each.form === el.form && each.checked,
          ))
      );
    };
    for (const [index, row] of elements.entries()) {
      const el = nodes[index];
      const code =
        el && row.kind === "input" && !inner ? parts.shownCode(el) : "";
      if (code) {
        // 로그인 화면이어도 준다. 사용자가 앱에 넣거나 확인할 번호다
        row.shown_code = code;
        continue;
      }
      if (
        inner &&
        purchaseAssigned &&
        el &&
        !row.toggle &&
        ["input", "textarea", "select", "editor"].includes(row.kind)
      )
        row.names = namesOf(el, row);
      // 고른 값은 통신사나 성별처럼 본인 정보일 수 있다. 고른 이름과 라디오의 checked 는 frames.ts 가 응답에서 뺀다.
      // 승인한 구매의 탭에서는 최상위 주문서처럼 고른 결제 수단을 알려야 승인한 것과 맞는지 비교할 수 있다
      if (
        inner &&
        !purchaseAssigned &&
        el &&
        (row.kind === "select" || row.radio)
      ) {
        row.value_withheld = true;
        if (row.radio ? answered(el) : el.value !== "")
          row.value_present = true;
        continue;
      }
      if (!el || !["input", "textarea", "select"].includes(row.kind)) continue;
      const secretValue = protectedValue(el, row);
      if (!hardBlocked) loginFields.push(fieldContext(el, row));
      if (secretValue || (hardBlocked && textField(el))) {
        row.value_withheld = true;
        if (el.value !== "") row.value_present = true;
      } else if (textField(el)) {
        const value = el.value;
        if (!value) {
          row.value_empty = true;
        } else {
          const masked = maskPrivate(value);
          row.value = parts.altered(
            value,
            cut(masked, Math.min(limits.MAX_FIELD_VALUE, remaining)),
          );
          remaining -= row.value.length;
          if (masked !== value) row.value_redacted = true;
          if (row.value.length < masked.length) row.value_truncated = true;
        }
      }
    }
  }

  return loginFields;
};
