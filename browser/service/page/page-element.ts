// 요소 하나의 종류와 이름, 역할, 양식, 표 제목과 칸의 앞뒤 글을 읽는다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageElement = ({ parts, text }) => {
  const { dom } = parts;
  const { clip, once } = text;

  const keySelector =
    "button,input[type=button],input[type=submit],[role=button]";
  const submitSelector = keySelector + ",a";
  const kindOf = (el) => {
    const tag = dom.tag(el).toLowerCase();
    if (
      dom.get(el, "isContentEditable") &&
      !["input", "textarea", "select"].includes(tag)
    )
      return "editor";
    if (tag === "a") return "link";
    if (tag === "input") {
      const type = (el.getAttribute("type") || "text").toLowerCase();
      return ["button", "submit", "reset", "image"].includes(type)
        ? "button"
        : "input";
    }
    if (tag === "select" || tag === "textarea") return tag;
    return "button";
  };
  const labelOf = (el, kind) => {
    const aria = dom.attr(el, "aria-label");
    if (aria) return clip(aria);
    if (kind === "input" || kind === "select" || kind === "textarea") {
      return clip(parts.fieldName(el));
    }
    if (dom.tag(el).toLowerCase() === "input")
      return clip(el.value || el.getAttribute("alt"));
    if (kind === "editor")
      return clip(
        dom.attr(el, "aria-placeholder") ||
          dom.attr(el, "data-placeholder") ||
          dom.attr(el, "title"),
      );
    return clip(
      (dom.text(el) || "").trim() ||
        dom.attr(el, "title") ||
        dom.attr(el, "alt") ||
        parts.caption(el),
    );
  };
  // name="action"인 칸이 form.action을 가려도 브라우저가 해석한 실제 제출 주소를 읽는다.
  const formAction = (form) =>
    Object.getOwnPropertyDescriptor(
      HTMLFormElement.prototype,
      "action",
    ).get.call(form);
  const searchInput = (form) => {
    if (
      !form ||
      dom.get(form, "method") !== "get" ||
      dom.get(form, "target") ||
      new URL(formAction(form)).origin !== location.origin
    )
      return null;
    const fields = Array.from(dom.fields(form)).filter(
      (field) => field.name && !field.disabled,
    );
    const input = fields[0];
    return fields.length === 1 &&
      input.type === "search" &&
      !input.readOnly &&
      /^(q|query|keyword|search)$/i.test(input.name)
      ? input
      : null;
  };
  const reasonOf = (el, kind, label) => {
    if (kind === "input" || kind === "select" || kind === "textarea") {
      return parts.secretField(el, label) ? "secret" : null;
    }
    return null;
  };
  // 고르는 칸은 비밀 글자를 담지 않는다. "유효기간 표시" 같은 선택지의 이름만으로는 그 칸과 양식을 잠그지 않는다.
  // 결제 화면인지 볼 때는 카드번호가 든 선택지도 신호라 reasonOf 를 쓴다
  const lockReasonOf = (el, kind, label) =>
    reasonOf(
      el,
      kind,
      dom.matches(el, "input[type=radio i],input[type=checkbox i]")
        ? ""
        : label,
    );
  const textField = (el) =>
    el.tagName === "TEXTAREA" ||
    (el.tagName === "INPUT" && ["text", "search", "url"].includes(el.type));
  const identityFilled = parts.identityFilled();
  const protectedValue = (el, row) =>
    identityFilled ||
    row.reason === "secret" ||
    parts.wasPassword(el) ||
    ["password", "email", "tel"].includes(el.type) ||
    ["email", "tel"].includes(el.inputMode) ||
    /^(?:disc|circle|square)$/.test(getComputedStyle(el).webkitTextSecurity) ||
    /(?:^|\s)(?:username|email|tel(?:-[a-z]+)?)(?=\s|$)/i.test(
      el.autocomplete || "",
    );
  // 합친 칸(rowspan, colspan)을 펼쳐 칸마다 차지하는 행과 열을 구한다. 큰 표를 칸마다 다시 훑지 않게 한 번만 구한다
  const layoutOf = once((table) => {
    const rows = Array.from(table.rows);
    const places = new Map();
    let section = null;
    let filled = [];
    for (const [y, row] of rows.entries()) {
      if (dom.parent(row) !== section) {
        section = dom.parent(row);
        filled = [];
      }
      let x = 0;
      for (const cell of row.cells) {
        while (filled[x] > y) x += 1;
        const right = x + cell.colSpan;
        const bottom = y + (cell.rowSpan || Infinity);
        places.set(cell, { x, right, y, bottom, section });
        for (; x < right; x += 1) filled[x] = bottom;
      }
    }
    const rowHeaders = Array.from(places).filter(
      ([cell]) =>
        cell.tagName === "TH" && !["col", "colgroup"].includes(cell.scope),
    );
    return { rows, places, rowHeaders };
  });
  const headerText = once((cell) => cell.innerText);
  const headerRow = once(
    (row) =>
      dom.parent(row).tagName === "THEAD" ||
      (row.querySelector(":scope > th") &&
        Array.from(row.cells).every(
          (cell, index) =>
            cell.tagName === "TH" ||
            (index === 0 &&
              !cell.innerText.trim() &&
              !cell.querySelector("input,textarea,select")),
        )),
  );
  // 칸의 행 제목과 열 제목이다. 하나만 고르면 "1" 같은 행 번호만 남아 열의 용도가 빠진다
  const tableHeaders = (el) => {
    const cell = el.closest("td,th");
    const table = cell?.closest("table");
    if (!table) return [];
    const { rows, places, rowHeaders } = layoutOf(table);
    const at = places.get(cell);
    if (!at) return [];
    const named = (cell.headers || "")
      .split(/\s+/)
      .map((id) => cell.getRootNode().getElementById?.(id))
      .filter(
        (header) =>
          header?.tagName === "TH" && header.closest("table") === table,
      );
    if (named.length) return named.map((header) => header.innerText);
    let rowHeader = null;
    for (const [header, place] of rowHeaders) {
      if (
        place.section === at.section &&
        place.y <= at.y &&
        at.y < place.bottom &&
        place.right <= at.x &&
        (!rowHeader || place.x > rowHeader.x)
      )
        rowHeader = { x: place.x, text: headerText(header) };
    }
    // 표 머리와, 이 칸 위로 가장 가까운 제목 행의 묶음을 본다
    const above = rows.slice(0, at.y);
    const near = new Set();
    for (const row of above.toReversed()) {
      if (headerRow(row)) near.add(row);
      else if (near.size) break;
    }
    const columns = above
      .filter((row) => near.has(row) || dom.parent(row).tagName === "THEAD")
      .flatMap((row) => Array.from(row.cells))
      .filter((header) => {
        const place = places.get(header);
        return place.x < at.right && at.x < place.right;
      })
      .map(headerText);
    return [rowHeader?.text, ...columns];
  };
  const fieldContext = (el, row) => {
    const description = el.closest("dd")?.previousElementSibling;
    const context = [
      ...Array.from(el.labels || [], (label) => label.innerText),
      ...(el.getAttribute("aria-labelledby") || "")
        .split(/\s+/)
        .map((id) => el.getRootNode().getElementById?.(id))
        .map((named) => named && dom.text(named)),
      ...tableHeaders(el),
      description?.tagName === "DT" ? description.innerText : "",
      el.closest("fieldset")?.querySelector(":scope > legend")?.innerText,
    ]
      .map(clip)
      .filter(Boolean);
    return {
      ref: row.ref,
      kind: row.kind,
      label: row.label,
      context: [...new Set(context)].slice(0, 8),
      type: clip(el.type),
      name: clip(el.name),
      id: clip(el.id),
      autocomplete: clip(el.autocomplete),
      inputmode: clip(el.inputMode),
    };
  };
  const roleOf = (el) => {
    const role = dom.attr(el, "role") || "";
    return parts.altered(role, role.toLowerCase());
  };
  // 켜고 끄는 요소다. 누르면 상태가 뒤집히므로 늘 쓰기다
  const toggleOf = (el, kind) =>
    (kind === "input" && ["checkbox", "radio"].includes(el.type)) ||
    ["checkbox", "radio", "switch"].includes(roleOf(el));
  // 켜짐 상태다. 정할 수 없으면(mixed, 속성 없음) null 이다
  const checkedOf = (el) => {
    if (dom.tag(el).toLowerCase() === "input") return el.checked;
    const aria = dom.attr(el, "aria-checked");
    return aria === "true" ? true : aria === "false" ? false : null;
  };
  const withoutHash = (url) => String(url).split("#")[0];
  // 양식을 제출하는 단추인가
  const submitsForm = (el) =>
    !!dom.get(el, "form") && ["submit", "image"].includes(dom.get(el, "type"));
  // 단추가 든 양식을 보내면 가는 곳이다. 보내도 되는지는 서버가 정한다
  const submissionOf = (el) => {
    const form = dom.get(el, "form");
    if (!form) return null;
    // 같은 주소에 다른 양식이나 주문이 들어와도 앞의 번호를 이어받지 않는다.
    // 원본에 formdata 사건을 일으키지 않도록 분리한 사본에서 제출 내용을 대조한다.
    const forms = (globalThis.fosPaymentForms ??= new WeakMap());
    if (dom.all(form, "input[type=password],input[type=file]").length)
      return null;
    const copy = document.implementation
      .createHTMLDocument()
      .importNode(form, true);
    const fields = Array.from(dom.fields(form));
    const index = fields.indexOf(el);
    const button = dom.fields(copy)[index];
    if (
      !button ||
      button.form !== copy ||
      fields.length !== dom.fields(copy).length
    )
      return null;
    const data = new FormData(copy, submitsForm(el) ? button : undefined);
    let seen = forms.get(el);
    if (!seen || seen.form !== form || !seen.same(data)) {
      const entries = Array.from(data);
      const same = (other) => {
        const now = Array.from(other);
        return (
          now.length === entries.length &&
          entries.every(
            ([key, value], i) =>
              key === now[i][0] &&
              typeof value === "string" &&
              value === now[i][1],
          )
        );
      };
      seen = {
        form,
        same,
        id: Array.from(crypto.getRandomValues(new Uint8Array(16)), (n) =>
          n.toString(16).padStart(2, "0"),
        ).join(""),
      };
      forms.set(el, seen);
    }
    const own = (name) => submitsForm(el) && dom.has(el, "form" + name);
    return {
      form: seen.id,
      url: withoutHash(own("action") ? el.formAction : formAction(form)),
      method: own("method") ? el.formMethod : dom.get(form, "method"),
      target: own("target") ? el.formTarget : dom.get(form, "target"),
    };
  };

  return {
    keySelector,
    submitSelector,
    kindOf,
    labelOf,
    formAction,
    searchInput,
    reasonOf,
    lockReasonOf,
    textField,
    protectedValue,
    fieldContext,
    roleOf,
    toggleOf,
    checkedOf,
    withoutHash,
    submitsForm,
    submissionOf,
  };
};
