// 로그인 판단(docs/features/browser/in-chat-login/design.md 의 「PR8 화면 요약」, 「PR8 값 넣기와 제출의 경계」)에 쓰는 화면 요약과 그 요소 번호로
// 하는 일이다. CDP Runtime.evaluate 의 식으로 격리된 실행 공간(Page.createIsolatedWorld)에서 돈다. 화면이 무엇인지는 모델 판단이 정하고, 이 식에는
// 사이트 이름, 승인 낱말, 단추 글 모양 규칙이 없다.
// 요소 번호(n)는 보이는지와 상관없이 ELEMENTS 에 맞는 요소 전체의 문서 차례라 같은 문서에서 다른 요소가 숨거나 나타나도 바뀌지 않는다.
// 번호를 DOM 에 적지 않는다. locate 는 요소를 화면 안으로 옮기고 그 가운데의 맨 위 요소가 그 요소나 그 안일 때 좌표를 돌려주고, focus 는
// 쓸 수 있는 입력 칸에 우리가 넣은 표시(data-fos-login)를 남기고 초점을 준다. choose 는 고를 칸(select)에서 글이 같은 선택지를 고른다. 모두 같은 문서(origin)이고 같은 번호의 요소가 같은 태그,
// 이름표(남은 시간처럼 바뀌는 숫자는 빼고 비교한다), 명령에 담긴 type, name, id, autocomplete 일 때만 다룬다. 이름표가 없는 칸 앞에 숨은 요소가 끼어
// 번호가 밀려도 다른 칸에 넣지 않는다. clear 는 번호 목록의 입력 칸을 비운다. 칸의 값, 선택 상태, 글쓰기 칸의 안 글은 돌려주지 않는다. 누르기는 서버가 CDP 로 한다.
// 같은 등록 도메인의 끼워진 화면에서도 그 화면의 격리된 실행 공간에서 같은 식이 돈다(설계 「PR9 같은 등록 도메인의 끼워진 화면」).
// keep 은 로그인 상태 유지 선택 하나의 켜짐을 읽고, 꺼져 있으면 누를 좌표를 돌려준다. 함께 누르기 전 동의 낱말 확인에 쓸 그 요소의 글을 돌려준다.
// markKeep 은 서버가 켠 유지 선택에 표시(data-fos-keep)를 남긴다(docs/features/browser/login-keep/design.md 의 「화면 요약」, 「원격 화면」).
// 사이트는 흔히 원래 체크 상자를 숨기고 그 label 을 그린다. 숨은 체크 상자라도 보이는 label 이 있으면 요소로 넣고, 맨 위 요소 확인과 좌표는 그 label 로 한다.
export const loginScreen = (command) => {
  const visible = (el) => {
    const box = el.getBoundingClientRect();
    if (box.width <= 0 || box.height <= 0) return false;
    const style = getComputedStyle(el);
    return (
      style.visibility !== "hidden" && style.display !== "none" && !el.disabled
    );
  };
  const clean = (text) => (text || "").replace(/\s+/g, " ").trim();
  return page(command || { op: "digest" });

  // 읽기 식(page-read.ts)의 요소 번호(e<N>)가 가리키는 요소다. 그 번호는 아래 선택자에 맞고 보이는 요소를 편집기 안 조각과 누를 수 없는 주소 없는 링크를 빼고 문서 차례로 센 N 번째다.
  // 선택자와 보이는 조건, 빼는 조건은 읽기 식과 같아야 하고, 이미지 테스트가 두 식의 글을 대조한다
  function refTargets(refs) {
    const REF_SELECTOR =
      "a[href], a:not([href]), button, input:not([type=hidden]), select, textarea, summary, [role=button], [role=link], [role=checkbox], [role=radio], [role=switch], [role=tab], [role=option], [contenteditable]:not([contenteditable=false])";
    // 주소(href) 없는 <a> 가운데 요소로 세지 않는 것이다. 글이 없거나, 다른 조작 요소를 감쌌거나, 이름표만 단 책갈피다.
    // 번호가 어긋나지 않게 읽기 식(page-read.ts)과 같은 글로 두고 서버 테스트가 대조한다
    const deadAnchor = (el, controls) => {
      if (!el.matches("a:not([href])") || el.hasAttribute("role")) return false;
      const name =
        el.getAttribute("aria-label") ||
        el.innerText ||
        el.getAttribute("title") ||
        el.getAttribute("alt") ||
        "";
      return (
        !name.trim() ||
        !!el.querySelector(controls) ||
        (!!el.name && getComputedStyle(el).cursor !== "pointer")
      );
    };
    const refVisible = (el) => {
      const closed = el.closest("details:not([open])");
      if (
        closed &&
        closed.querySelector(":scope > summary")?.contains(el) !== true
      )
        return false;
      const box = el.getBoundingClientRect();
      if (box.width <= 0 || box.height <= 0) return false;
      const style = getComputedStyle(el);
      return style.visibility !== "hidden" && style.display !== "none";
    };
    const wanted = new Set(
      (refs || [])
        .map((ref) => Number(String(ref).replace(/^e/, "")))
        .filter((n) => Number.isInteger(n) && n > 0),
    );
    if (!wanted.size) return [];
    const last = Math.max(...wanted);
    const found = [];
    let seen = 0;
    for (const el of document.querySelectorAll(REF_SELECTOR)) {
      if (
        el.isContentEditable &&
        el.parentElement &&
        el.parentElement.isContentEditable
      )
        continue;
      if (!refVisible(el)) continue;
      if (deadAnchor(el, REF_SELECTOR)) continue;
      seen += 1;
      if (wanted.has(seen)) found.push({ ref: "e" + seen, el });
      if (seen >= last) break;
    }
    return found;
  }

  // 여는 항목은 창 밖에 남을 수 있다. 앱과 본인 정보 칸을 함께 담는 가장 가까운 창이나 양식을 찾는다.
  // 칸이 없으면 요청 단추까지 포함해 앱 단추만 있는 줄로 범위가 좁아지지 않게 한다.
  function authFields(order, refs, visibleAll) {
    const anchors = order.anchorNumbers
      ? order.anchorNumbers
          .map((n) => visibleAll.find(([i]) => i === n)?.[1])
          .filter(Boolean)
      : refs
          .filter(({ ref }) => order.authRefs.includes(ref))
          .map(({ el }) => el);
    if (!anchors.length) return [];
    let common = anchors[0];
    while (common && !anchors.every((el) => common.contains(el)))
      common = common.parentElement;
    const boundary =
      "dialog, [role=dialog], [role=alertdialog], [aria-modal=true], [popover]";
    let scope = common;
    let layer = null;
    for (
      let node = common;
      node && node !== document.body;
      node = node.parentElement
    ) {
      const style = getComputedStyle(node);
      if (node.matches(boundary) || style.position === "fixed") {
        scope = node;
        break;
      }
      // 쪽 전체를 감싼 양식 안에도 별도 팝업이 뜬다. 명시적인 창이 없으면 형제 칸까지 담는 레이어를 우선한다.
      if (!layer && (style.position === "absolute" || style.zIndex !== "auto"))
        layer = node;
      if (node.tagName === "FORM") {
        scope = layer || node;
        break;
      }
      if (layer) scope = layer;
    }
    return visibleAll
      .filter(([, el]) => {
        if (!el.matches("input, textarea, select")) return false;
        if (scope?.tagName === "FORM" && el.form === scope) return true;
        if (!scope?.contains(el)) return false;
        // 단추가 양식 밖에 있어도 인증 창 안의 양식은 검사한다. 창 밖의 별도 양식에 연결된 칸은 제외한다.
        return (
          !el.form ||
          scope.contains(el.form) ||
          anchors.some(
            (target) => target.form === el.form || el.form.contains(target),
          )
        );
      })
      .map(([n]) => n);
  }

  // 유지 선택 하나를 다룬다. 같은 문서의 같은 번호와 서명인 요소일 때만 다룬다. 켜짐은 돌려주지만 화면 요약에는 넣지 않는다
  function keep(order, all, attrs, labelOf, shown, labelBox, identity) {
    const el = all[order.n];
    const own = el && attrs(el);
    const same =
      el &&
      (!order.identity || identity(el) === order.identity) &&
      performance.timeOrigin === order.origin &&
      el.tagName.toLowerCase() === order.tag &&
      labelOf(el).replace(/\d/g, "") === order.label.replace(/\d/g, "") &&
      Object.keys(own).every(
        (key) => order[key] === undefined || own[key] === order[key],
      ) &&
      shown(el);
    if (!same) return { top: window === window.top, ok: false };
    if (order.op === "markKeep") {
      el.setAttribute("data-fos-keep", "");
      return { top: window === window.top, ok: true };
    }
    const checked =
      el instanceof HTMLInputElement
        ? el.checked
        : el.getAttribute("aria-checked") === "true";
    // 동의 낱말 확인의 재료다. 그 요소의 이름표, 안 글(단추 모양 input 은 화면에 보이는 value 와 alt), 연결된 label 과 감싼 label 의 글이고,
    // 유지 질문 단추(dialog)면 가장 가까운 대화 상자 안의 보이는 글 전체다. 칸에 넣은 값은 읽지 않는다
    const buttonInput =
      el instanceof HTMLInputElement &&
      ["submit", "button", "reset", "image"].includes(el.type);
    const shownText =
      el instanceof HTMLInputElement
        ? buttonInput
          ? `${el.value || ""} ${el.alt || ""}`
          : ""
        : el.innerText || el.textContent || "";
    const parts = [el.getAttribute("aria-label") || "", shownText];
    for (const id of (el.getAttribute("aria-labelledby") || "")
      .split(/\s+/)
      .filter(Boolean)) {
      const named = document.getElementById(id);
      if (named) parts.push(named.innerText || named.textContent || "");
    }
    const byId = el.id
      ? document.querySelector(`label[for="${CSS.escape(el.id)}"]`)
      : null;
    if (byId) parts.push(byId.innerText || byId.textContent || "");
    if (el.closest("label")) parts.push(el.closest("label").innerText || "");
    if (order.dialog) {
      const box = el.closest(
        "dialog[open], [role=dialog], [role=alertdialog], [aria-modal=true]",
      );
      if (box) parts.push(box.innerText || "");
    }
    const consent = clean(parts.join(" ")).slice(0, 4000);
    if (checked)
      return { top: window === window.top, ok: true, checked: true, consent };
    // 숨은 체크 상자는 그 label 을 누른다
    const target = visible(el) ? el : labelBox(el);
    if (!target) return { top: window === window.top, ok: false };
    target.scrollIntoView({ block: "center", behavior: "instant" });
    // 여러 줄로 감긴 label 은 전체 상자의 가운데가 글 밖일 수 있어 첫 줄 상자의 가운데를 누른다
    const rects = Array.from(target.getClientRects()).filter(
      (rect) => rect.width > 0 && rect.height > 0,
    );
    const box = rects.length ? rects[0] : target.getBoundingClientRect();
    const x = box.left + box.width / 2;
    const y = box.top + box.height / 2;
    const top = document.elementFromPoint(x, y);
    const hit =
      Boolean(top) &&
      (top === target ||
        target.contains(top) ||
        top === el ||
        el.contains(top));
    return {
      top: window === window.top,
      ok: hit,
      checked: false,
      x,
      y,
      consent,
    };
  }

  function page(order) {
    const ELEMENTS =
      "a[href], button, input, select, textarea, [role=button], [role=link], [role=checkbox], [role=radio], [role=switch], [role=tab], [role=option]";
    const all = Array.from(document.querySelectorAll(ELEMENTS));
    // 그림은 따로 센다. 늦게 뜬 그림이 칸 앞에 끼어도 칸과 단추의 번호가 밀리지 않게 그림 번호는 PICTURES 부터다
    const PICTURES = 100000;
    const pics = Array.from(document.querySelectorAll("img, canvas"));
    const picture = (el) => el.tagName === "IMG" || el.tagName === "CANVAS";
    const pictureFits = (el) => {
      const box = el.getBoundingClientRect();
      return (
        box.width >= 60 &&
        box.height >= 20 &&
        box.width * box.height < (window.innerWidth * window.innerHeight) / 2
      );
    };
    const checkboxInput = (el) =>
      el instanceof HTMLInputElement && el.type === "checkbox";
    // 체크 상자의 보이는 이름표다. 연결된 label(for) 이 먼저이고 없으면 감싼 label 이다. 보이지 않으면 null 이다
    const labelBox = (el) => {
      if (!checkboxInput(el)) return null;
      const byId = el.id
        ? document.querySelector(`label[for="${CSS.escape(el.id)}"]`)
        : null;
      const found = byId || el.closest("label");
      return found && visible(found) && !found.closest("[aria-hidden=true]")
        ? found
        : null;
    };
    // 숨은 체크 상자는 보이는 label 이 있을 때만 요소로 본다. 쓸 수 없는 체크 상자는 넣지 않는다
    const shown = (el) =>
      !el.closest("[aria-hidden=true]") &&
      (el.tagName !== "INPUT" || el.type !== "hidden") &&
      (visible(el) ||
        (checkboxInput(el) && !el.disabled && Boolean(labelBox(el))));
    // data:, blob: 주소는 그림 자체라 이름으로 쓰지 않는다(그림을 모델에 보내지 않는다)
    const fileName = (src) => {
      if (
        ["data:", "blob:"].some((scheme) =>
          (src || "").toLowerCase().startsWith(scheme),
        )
      )
        return "";
      const name = (src || "").split(/[?#]/)[0].split("/").pop() || "";
      try {
        return decodeURIComponent(name);
      } catch {
        // EUC-KR 로 적은 이름이나 "50%.png" 처럼 풀 수 없는 이름은 적힌 그대로 쓴다
        return name;
      }
    };
    // 아이콘만 있는 단추와 이름 문단이 한 쌍인 경우에만 옆 글을 쓴다.
    const caption = (el) => {
      if (
        !el.matches(
          "button, a, [role=button], [role=radio], input[type=radio]",
        ) ||
        !el.parentElement
      )
        return "";
      const labels = el.parentElement.querySelectorAll(":scope > p");
      return labels.length === 1 &&
        visible(labels[0]) &&
        el.parentElement.querySelectorAll(ELEMENTS).length === 1
        ? labels[0].innerText
        : "";
    };
    const labelOf = (el) => {
      const byId = el.id
        ? document.querySelector(`label[for="${CSS.escape(el.id)}"]`)
        : null;
      const image = el.querySelector && el.querySelector("img");
      const typed =
        el.tagName === "INPUT" && ["submit", "button"].includes(el.type)
          ? el.value
          : "";
      const text = ["INPUT", "SELECT", "TEXTAREA"].includes(el.tagName)
        ? typed
        : picture(el)
          ? ""
          : el.innerText;
      return clean(
        el.getAttribute("aria-label") ||
          (byId && byId.innerText) ||
          (el.closest("label") && el.closest("label").innerText) ||
          el.getAttribute("placeholder") ||
          clean(text) ||
          caption(el) ||
          el.getAttribute("title") ||
          el.getAttribute("alt") ||
          (el.tagName === "IMG" && fileName(el.getAttribute("src"))) ||
          (image &&
            (image.getAttribute("alt") ||
              fileName(image.getAttribute("src")))) ||
          "",
      )
        .slice(0, 80)
        .trim();
    };
    // 결제 창의 칸은 넣기 전에 autocomplete 를 끈다. 지금 값이 우리가 넣은 off 일 때만 원래 값으로 비교한다.
    // 그 뒤 사이트가 다른 값으로 바꿨으면 그 값으로 비교해 바뀐 칸으로 본다
    const autocompletes = (globalThis.__fosAutocompletes ??= new WeakMap());
    const autocomplete = (el) => {
      const now = el.getAttribute("autocomplete") || "";
      return now === "off" ? (autocompletes.get(el) ?? now) : now;
    };
    const attrs = (el) => ({
      type: (el.getAttribute("type") || "").toLowerCase(),
      name: (el.getAttribute("name") || "").slice(0, 40),
      id: (el.id || "").slice(0, 40),
      autocomplete: autocomplete(el).slice(0, 40),
    });
    const host = (href) => {
      try {
        return new URL(href, location.href).host;
      } catch {
        return "";
      }
    };
    const forms = Array.from(document.forms);
    // 같은 번호와 속성으로 노드를 바꾼 경우도 구별한다. 문서 밖으로 DOM 참조를 넘기지 않는다.
    const identity = (el) => {
      const ids = (globalThis.__fosLoginIds ??= new WeakMap());
      if (!ids.has(el)) ids.set(el, crypto.randomUUID());
      return ids.get(el);
    };
    if (order.op === "clearPinned") {
      for (const el of all) {
        if (!order.ids.includes(globalThis.__fosLoginIds?.get(el))) continue;
        if (el instanceof HTMLSelectElement) el.selectedIndex = -1;
        else if (el instanceof HTMLInputElement) el.value = "";
        else continue;
        el.dispatchEvent(new Event("input", { bubbles: true }));
        el.dispatchEvent(new Event("change", { bubbles: true }));
      }
      return { ok: true };
    }
    // 끼워진 화면 칸에 넣기 전에 최상위 문서에도 넣은 표시를 남긴다. 다시 뜬 Control Plane 이 남은 로그인 탭을 최상위 표시로 찾기 때문이다
    if (order.op === "mark") {
      document.documentElement.setAttribute("data-fos-login", "");
      return { top: window === window.top, ok: true };
    }
    // 결제 창에 본인 정보를 넣기 전에 남긴다. 화면 읽기가 이 표시로 칸의 값을 가리고 사진을 거절한다(page-read.ts 의 identityFilled).
    // 사이트가 문서를 통째로 다시 쓰면 속성이 사라지므로, 창에 붙어 문서가 바뀌기 전까지 남는 performance 표시도 함께 둔다
    if (order.op === "markIdentity") {
      document.documentElement.setAttribute("data-fos-identity", "");
      performance.mark("data-fos-identity");
      return { top: window === window.top, ok: true };
    }
    if (order.op === "clear") {
      const setter = Object.getOwnPropertyDescriptor(
        HTMLInputElement.prototype,
        "value",
      ).set;
      for (const n of order.ns || []) {
        const el = all[n];
        if (el instanceof HTMLInputElement && el.value !== "") {
          setter.call(el, "");
          el.dispatchEvent(new Event("input", { bubbles: true }));
        }
        if (el instanceof HTMLSelectElement && el.selectedIndex > 0) {
          el.selectedIndex = 0;
          el.dispatchEvent(new Event("change", { bubbles: true }));
        }
      }
      return { top: window === window.top, ok: true };
    }
    // 간편인증 카드가 고를 칸(select)의 보이는 선택지 글이다. 값은 돌려주지 않는다
    if (order.op === "options") {
      const options = {};
      for (const n of order.ns || []) {
        const el = all[n];
        if (el instanceof HTMLSelectElement)
          options[n] = Array.from(el.options)
            .filter((option) => !option.disabled && option.value !== "")
            .slice(0, 30)
            .map((option) => clean(option.text).slice(0, 40));
      }
      return { top: window === window.top, ok: true, options };
    }
    if (order.op === "keep" || order.op === "markKeep")
      return keep(order, all, attrs, labelOf, shown, labelBox, identity);
    if (
      order.op === "focused" ||
      order.op === "locate" ||
      order.op === "focus" ||
      order.op === "box" ||
      order.op === "choose"
    ) {
      // 글자 입력으로 앞 요소의 번호가 밀려도 같은 노드에 초점이 남았는지 본다.
      const el =
        order.op === "focused" && order.identity
          ? document.activeElement
          : order.n >= PICTURES
            ? pics[order.n - PICTURES]
            : all[order.n];
      const own = el && attrs(el);
      const same =
        el &&
        (!order.identity || identity(el) === order.identity) &&
        performance.timeOrigin === order.origin &&
        el.tagName.toLowerCase() === order.tag &&
        labelOf(el).replace(/\d/g, "") === order.label.replace(/\d/g, "") &&
        Object.keys(own).every(
          (key) => order[key] === undefined || own[key] === order[key],
        ) &&
        shown(el);
      if (!same) return { top: window === window.top, ok: false };
      el.scrollIntoView({ block: "center", behavior: "instant" });
      if (order.op === "focused") {
        const box = el.getBoundingClientRect();
        return {
          ok:
            document.hasFocus() &&
            document.activeElement === el &&
            !el.matches(":disabled,input[readonly]") &&
            document.elementFromPoint(
              box.left + box.width / 2,
              box.top + box.height / 2,
            ) === el,
        };
      }
      if (order.op === "box") {
        if (!pictureFits(el)) return { ok: false };
        const box = el.getBoundingClientRect();
        return {
          top: window === window.top,
          ok: picture(el),
          x: box.left + window.scrollX,
          y: box.top + window.scrollY,
          width: box.width,
          height: box.height,
          viewWidth: window.innerWidth,
          viewHeight: window.innerHeight,
        };
      }
      if (order.op === "choose" || order.op === "focus" || order.op === "box") {
        const rect = el.getBoundingClientRect();
        if (
          document.elementFromPoint(
            rect.left + rect.width / 2,
            rect.top + rect.height / 2,
          ) !== el
        )
          return { ok: false };
      }
      if (order.op === "choose") {
        // 고를 칸에서 글이 같은 선택지 하나를 고른다. 사람이 카드에서 고른 글이고, 같은 글이 둘 이상이거나 없으면 고르지 않는다
        if (!(el instanceof HTMLSelectElement))
          return { top: window === window.top, ok: false };
        const matched = Array.from(el.options).filter(
          (option) =>
            !option.matches(":disabled") &&
            option.value &&
            clean(option.text) === order.option,
        );
        if (matched.length !== 1)
          return { top: window === window.top, ok: false };
        document.documentElement.setAttribute("data-fos-login", "");
        el.selectedIndex = matched[0].index;
        el.dispatchEvent(new Event("input", { bubbles: true }));
        el.dispatchEvent(new Event("change", { bubbles: true }));
        return { top: window === window.top, ok: true };
      }
      if (order.op === "focus") {
        if (!(el instanceof HTMLInputElement) || el.readOnly)
          return { top: window === window.top, ok: false };
        if (order.unmarked) {
          // 끄지 않으면 다른 문서로 갔다가 뒤로 올 때 Chromium 이 표시 없는 새 문서의 칸에 값을 되살린다
          if (!autocompletes.has(el))
            autocompletes.set(el, el.getAttribute("autocomplete") || "");
          el.setAttribute("autocomplete", "off");
        } else document.documentElement.setAttribute("data-fos-login", "");
        el.focus();
        el.select();
        // 끼워진 화면에서는 이 문서가 초점을 쥐었는지(focused)도 서버가 본다. 다른 화면이 초점을 쥐면 글자가 그 화면으로 가기 때문이다
        // 초점이 다른 요소로 갔으면 칸의 값 대신 그 요소의 태그만 알린다
        const active = document.activeElement;
        return {
          top: window === window.top,
          ok: active === el,
          focused: document.hasFocus(),
          why:
            active === el
              ? ""
              : `active_${active ? active.tagName.toLowerCase() : "none"}`,
        };
      }
      const box = el.getBoundingClientRect();
      const x = box.left + box.width / 2;
      const y = box.top + box.height / 2;
      const top = document.elementFromPoint(x, y);
      return {
        top: window === window.top,
        ok: Boolean(top) && (top === el || el.contains(top)),
        x,
        y,
      };
    }
    const elements = [];
    const entry = (n, el) => ({
      n,
      ...(order.pin
        ? {
            identity: identity(el),
            formIdentity: el.form ? identity(el.form) : null,
            readOnly: !!el.readOnly,
          }
        : {}),
      tag: el.tagName.toLowerCase(),
      ...attrs(el),
      role: el.getAttribute("role") || "",
      label: labelOf(el),
      form: el.form ? forms.indexOf(el.form) : -1,
      href: el.tagName === "A" ? host(el.getAttribute("href")) : "",
      disabled:
        Boolean(el.disabled) || el.getAttribute("aria-disabled") === "true",
    });
    // 보이는 요소가 200개를 넘으면 떠 있는 창(대화 상자, 고정 위치)의 요소, 글자 칸, 단추, 링크, 그 밖의 차례로 골라 문서 차례로 담는다.
    // 링크가 많은 화면 끝에 붙은 로그인 창도 판단에 보이게 하려는 것이다. 번호는 문서 차례 그대로다
    const visibleAll = Array.from(all.entries()).filter(([, el]) => shown(el));
    const floating = (el) => {
      if (
        el.closest(
          "dialog[open], [role=dialog], [role=alertdialog], [aria-modal=true]",
        )
      )
        return true;
      for (
        let node = el;
        node && node !== document.body;
        node = node.parentElement
      ) {
        const position = getComputedStyle(node).position;
        if (position === "fixed" || position === "sticky") return true;
      }
      return false;
    };
    // 체크 상자와 스위치는 입력 칸과 같은 차례다. 링크가 많은 로그인 화면에서 유지 선택이 링크보다 먼저 빠지지 않게 하려는 것이다
    const kind = (el) =>
      ["INPUT", "TEXTAREA", "SELECT"].includes(el.tagName) ||
      ["checkbox", "switch"].includes(el.getAttribute("role"))
        ? 0
        : el.tagName === "BUTTON" || el.getAttribute("role") === "button"
          ? 1
          : el.tagName === "A"
            ? 2
            : 3;
    // 조작 도구가 누르거나 글자를 넣으려는 요소(refs)는 꼭 담는다. 레이어 팝업 안의 링크 모양 간편 로그인 단추가 링크 수백 개에 밀려 빠지지 않게 하려는 것이다.
    // 먼저 대상 없이 200개를 고르고, 대상과 그 안팎 요소가 그 안에 있으면 그대로 둔다. 그래서 요약이 대상 없을 때와 같아 같은 화면의 판단을 다시 쓴다.
    // 빠졌을 때만 순위가 가장 낮은 요소를 대상으로 바꾼다(docs/features/browser/in-chat-login/design.md 의 「PR9 비서 도구 거절」)
    const refs = refTargets(order.refs);
    const targets = refs.map(({ el }) => el);
    const targeted = (el) =>
      targets.some(
        (target) => target === el || target.contains(el) || el.contains(target),
      );
    let chosen = visibleAll;
    if (visibleAll.length > 200) {
      const ranked = visibleAll
        .map(([n, el]) => ({ n, el, rank: (floating(el) ? 0 : 4) + kind(el) }))
        .sort((a, b) => a.rank - b.rank || a.n - b.n);
      const picked = ranked.slice(0, 200);
      const extra = ranked
        .slice(200)
        .filter(({ el }) => targeted(el))
        .slice(0, 20);
      const kept = picked.filter(({ el }) => targeted(el));
      const rest = picked.filter(({ el }) => !targeted(el));
      chosen = (
        extra.length
          ? kept.concat(extra, rest.slice(0, 200 - kept.length - extra.length))
          : picked
      )
        .sort((a, b) => a.n - b.n)
        .map(({ n, el }) => [n, el]);
    }
    for (const [n, el] of chosen) elements.push(entry(n, el));
    let pictures = 0;
    for (const [n, el] of pics.entries()) {
      if (pictures >= 20 || !shown(el) || !pictureFits(el)) continue;
      pictures += 1;
      elements.push(entry(PICTURES + n, el));
    }
    // 직접 글 노드를 가진 보이는 요소가 글 덩어리다. 누를 수 있는 요소 안의 글은 그 요소 번호(within)를 함께 둔다
    const textOf = (el) => {
      if (
        [
          "SCRIPT",
          "STYLE",
          "NOSCRIPT",
          "TEMPLATE",
          "TEXTAREA",
          "OPTION",
        ].includes(el.tagName) ||
        el.isContentEditable
      )
        return "";
      if (
        !Array.from(el.childNodes).some(
          (node) => node.nodeType === Node.TEXT_NODE && node.textContent.trim(),
        )
      )
        return "";
      if (!visible(el) || el.closest("[aria-hidden=true]")) return "";
      return clean(
        Array.from(el.childNodes)
          .filter((node) => node.nodeType === Node.TEXT_NODE)
          .map((node) => node.textContent)
          .join(" "),
      )
        .slice(0, 200)
        .trim();
    };
    // 사이트가 띄운 창(대화 상자)의 글은 문서 전체에서 먼저 30개까지 모아 맨 앞에 dialog 로 둔다. 문서 끝에 붙는 오류 창이 150개 상한이나
    // 크기 상한에 밀려 빠지지 않게 하려는 것이다(docs/features/browser/in-chat-login/design.md 의 「오류 창의 글을 모은다」)
    const DIALOGS =
      "[role=dialog], [role=alertdialog], [role=alert], [aria-modal=true], dialog[open]";
    const texts = [];
    const taken = new Set();
    for (const box of document.body
      ? document.body.querySelectorAll(DIALOGS)
      : []) {
      for (const el of [box, ...box.querySelectorAll("*")]) {
        if (texts.length >= 30) break;
        if (taken.has(el)) continue;
        taken.add(el);
        const text = textOf(el);
        const holder = el.closest(ELEMENTS);
        if (text)
          texts.push({
            n: texts.length,
            text,
            within: holder ? all.indexOf(holder) : -1,
            dialog: true,
          });
      }
    }
    const limit = texts.length + 150;
    for (const el of document.body ? document.body.querySelectorAll("*") : []) {
      if (texts.length >= limit) break;
      if (taken.has(el)) continue;
      const text = textOf(el);
      const holder = el.closest(ELEMENTS);
      if (text)
        texts.push({
          n: texts.length,
          text,
          within: holder ? all.indexOf(holder) : -1,
        });
    }
    const frames = Array.from(document.querySelectorAll("iframe"))
      .filter(
        (frame) =>
          visible(frame) &&
          host(frame.src) &&
          host(frame.src) !== location.host,
      )
      .slice(0, 10)
      .map((frame) => ({
        host: host(frame.src),
        width: Math.round(frame.getBoundingClientRect().width),
        height: Math.round(frame.getBoundingClientRect().height),
      }));
    return {
      top: window === window.top,
      url: location.origin + location.pathname,
      title: clean(document.title).slice(0, 200).trim(),
      timeOrigin: performance.timeOrigin,
      texts,
      elements,
      frames,
      // 읽기 식의 요소 번호가 가리킨 요소의 이 요약 번호다. 요약 요소가 아니면 -1 이다. 간편인증 카드 요청이 비서가 적은 요소를 찾는 데 쓴다
      ...(order.authRefs || order.anchorNumbers
        ? { authFields: authFields(order, refs, visibleAll) }
        : {}),
      refs: refs.map(({ ref, el }) => ({ ref, n: all.indexOf(el) })),
    };
  }
};
