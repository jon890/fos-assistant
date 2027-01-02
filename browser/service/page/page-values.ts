// 입력 칸의 값을 요소에 채운다. 값을 주지 않을 칸에는 값이 있는지만 남긴다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageValues = ({
  command,
  limits,
  submittableAddress,
  parts,
  text,
  traits,
  secret,
  press,
  list,
}) => {
  const { dom, visible } = parts;
  const { cut, maskPrivate } = text;
  const { textField, protectedValue, fieldContext } = traits;
  const { hasSecret } = secret;
  const { orderScreen } = press;
  const { elements, nodes } = list;

  const loginFields = [];
  // 끼워진 화면의 읽기다. 칸의 값은 주지 않고 값이 있는지만 알린다
  const inner = command?.inner === true;
  // 끼워진 화면의 사실을 화면마다 따로 주는 읽기다(frames.ts 의 readFrames). 고른 것과 칸의 이름을 그대로 준다
  const facts = command?.facts === true;
  const namesOf = (el, row) => {
    const known = fieldContext(el, row);
    const own = ["placeholder", "title"].map((each) => dom.attr(el, each));
    const { label, name, id, autocomplete, inputmode, context } = known;
    const names = [
      label,
      ...own,
      name,
      id,
      autocomplete,
      inputmode,
      ...context,
    ];
    return [...new Set([...names, ...parts.nearTexts(el)].filter(Boolean))];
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
      // 인증번호나 카드번호 칸이 보이는 화면에서는 이름이나 생년월일 같은 다른 칸의 값도 주지 않는다
      hasSecret ||
      // 이름표 없는 비밀 칸을 화면 제목이 말하는 인증 화면도 같다
      elements.some(
        (row, at) => row.reason === "secret" && parts.secretTitled(nodes[at]),
      ) ||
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
      if (el && parts.privateChoice(el)) continue;
      const field = ["input", "textarea", "select", "editor"];
      if (facts && el && !row.toggle && field.includes(row.kind))
        row.names = namesOf(el, row);
      const code =
        el && row.kind === "input" && !inner ? parts.shownCode(el) : "";
      if (code) {
        // 로그인 화면이어도 준다. 사용자가 앱에 넣거나 확인할 번호다
        row.shown_code = code;
        continue;
      }
      // 고른 값은 통신사나 성별처럼 본인 정보일 수 있다. 고른 이름과 라디오의 checked 는 frames.ts 가 응답에서 뺀다
      if (inner && !facts && el && (row.kind === "select" || row.radio)) {
        row.value_withheld = true;
        if (row.radio ? answered(el) : el.value !== "")
          row.value_present = true;
        continue;
      }
      if (!el || !["input", "textarea", "select"].includes(row.kind)) continue;
      // 사진 검사와 같은 판정이다. 제목이나 둘레 글이 비밀 칸이라고 하면 이름표와 상관없이 짧은 번호를 주지 않는다
      const secretValue =
        protectedValue(el, row) ||
        (textField(el) &&
          (parts.headings(el).some(parts.secretName) ||
            parts.secretDigits(el)));
      if (!hardBlocked) loginFields.push(fieldContext(el, row));
      if (secretValue || (hardBlocked && textField(el))) {
        row.value_withheld = true;
        if (facts) delete row.selected;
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
