import { screenParts } from "../page/screen-parts.ts";

// 로그인 판단(docs/features/browser/in-chat-login/design.md 의 「PR8 화면 요약」, 「PR8 값 넣기와 제출의 경계」)에 쓰는 화면 요약과 그 요소 번호로
// 하는 일이다. CDP Runtime.evaluate 의 식으로 격리된 실행 공간(Page.createIsolatedWorld)에서 돈다. 화면이 무엇인지는 모델 판단이 정하고, 이 식에는
// 사이트 이름, 승인 낱말, 단추 글 모양 규칙이 없다.
// 요소 번호(n)는 보이는지와 상관없이 ELEMENTS 에 맞는 요소 전체의 문서 차례라 같은 문서에서 다른 요소가 숨거나 나타나도 바뀌지 않는다.
// 번호를 DOM 에 적지 않는다. locate 는 요소를 화면 안으로 옮기고 그 가운데의 맨 위 요소가 그 요소나 그 안일 때 좌표를 돌려주고, focus 는
// 쓸 수 있는 입력 칸에 우리가 넣은 표시(data-fos-login)를 남기고 초점을 준다. choose 는 고를 칸(select)에서 글이 같은 선택지를 고른다. 모두 같은 문서(origin)이고 같은 번호의 요소가 같은 태그,
// 이름표(남은 시간처럼 바뀌는 숫자는 빼고 비교한다), 명령에 담긴 type, name, id, autocomplete 일 때만 다룬다. 이름표가 없는 칸 앞에 숨은 요소가 끼어
// 번호가 밀려도 다른 칸에 넣지 않는다. clear 는 번호 목록의 입력 칸을 비운다. 칸의 값, 고른 선택지, 글쓰기 칸의 안 글은 돌려주지 않는다. 체크 상자, 스위치,
// 라디오는 지금 켜짐(checked)만 돌려준다. 본인 정보 선택지는 판단 요약에 켜짐과 누를 수 있는지를 주지 않는다. 누르기는 서버가 CDP 로 한다.
// 같은 등록 도메인의 끼워진 화면에서도 그 화면의 격리된 실행 공간에서 같은 식이 돈다(설계 「PR9 같은 등록 도메인의 끼워진 화면」).
// keep 은 로그인 상태 유지 선택 하나의 켜짐을 읽고, 꺼져 있으면 누를 좌표를 돌려준다.
// markKeep 은 서버가 켠 유지 선택에 표시(data-fos-keep)를 남긴다(docs/features/browser/login-keep/design.md 의 「화면 요약」, 「원격 화면」).
// 사이트는 흔히 원래 체크 상자를 숨기고 그 label 을 그린다. 숨은 체크 상자라도 보이는 label 이 있으면 요소로 넣고, 맨 위 요소 확인과 좌표는 그 label 로 한다.
// 보이는지, 요소 번호(e<N>)를 세는 차례, 이름표와 이웃 글은 비서의 읽기와 같은 함수(screen-parts.ts)를 parts 로 받아 쓴다.
export const loginScreen = (command, parts) => {
  const { dom } = parts;
  const visible = (el) => parts.visible(el) && !dom.get(el, "disabled");
  const clean = (text) => (text || "").replace(/\s+/g, " ").trim();
  // 체크 상자, 스위치, 라디오인가. 그 밖의 요소는 켜짐이 없다
  const toggle = (el) =>
    el instanceof HTMLInputElement
      ? ["checkbox", "radio"].includes(el.type)
      : ["checkbox", "radio", "switch"].includes(dom.attr(el, "role"));
  const on = (el) =>
    el instanceof HTMLInputElement
      ? el.checked
      : dom.attr(el, "aria-checked") === "true";
  return page(command || { op: "digest" });

  // 읽기 식(page-read.ts)의 요소 번호(e<N>)가 가리키는 요소다. 두 식이 같은 차례(listed)로 센다
  function refTargets(refs) {
    const wanted = new Set(
      (refs || [])
        .map((ref) => Number(String(ref).replace(/^e/, "")))
        .filter((n) => Number.isInteger(n) && n > 0),
    );
    if (!wanted.size) return [];
    const last = Math.max(...wanted);
    const found = [];
    let seen = 0;
    for (const el of parts.listed()) {
      seen += 1;
      if (wanted.has(seen)) found.push({ ref: "e" + seen, el });
      if (seen >= last) break;
    }
    return found;
  }

  // 앱과 본인 정보 칸을 함께 담는 가장 가까운 창이나 양식을 찾는다.
  // 칸이 없으면 요청 단추까지 포함해 앱 단추만 있는 줄로 범위가 좁아지지 않게 한다.
  function authFields(order, refs, visibleAll) {
    const anchors = order.anchorNumbers
      ? order.anchorNumbers
          .map((n) => visibleAll.find(([i]) => i === n)?.[1])
          .filter(Boolean)
      : refs
          .filter(({ ref }) => order.authRefs.includes(ref))
          .map(({ el }) => el);
    if (!anchors.length) return { authFields: [], authControls: [] };
    let common = anchors[0];
    while (common && !anchors.every((el) => dom.contains(common, el)))
      common = dom.parent(common);
    const boundary =
      "dialog, [role=dialog], [role=alertdialog], [aria-modal=true], [popover]";
    let scope = common;
    let layer = null;
    for (
      let node = common;
      node && node !== document.body;
      node = dom.parent(node)
    ) {
      const style = getComputedStyle(node);
      if (dom.matches(node, boundary) || style.position === "fixed") {
        scope = node;
        break;
      }
      // 쪽 전체를 감싼 양식 안에도 별도 팝업이 뜬다. 명시적인 창이 없으면 형제 칸까지 담는 레이어를 우선한다.
      if (!layer && (style.position === "absolute" || style.zIndex !== "auto"))
        layer = node;
      if (dom.tag(node) === "FORM") {
        scope = layer || node;
        break;
      }
      if (layer) scope = layer;
    }
    const scoped = visibleAll.filter(([, el]) => {
      if (!scope) return false;
      if (dom.tag(scope) === "FORM" && el.form === scope) return true;
      if (!dom.contains(scope, el)) return false;
      // 단추가 양식 밖에 있어도 인증 창 안의 양식은 검사한다. 창 밖의 별도 양식에 연결된 칸은 제외한다.
      return (
        !el.form ||
        dom.contains(scope, el.form) ||
        anchors.some(
          (target) =>
            dom.get(target, "form") === el.form ||
            dom.contains(el.form, target),
        )
      );
    });
    const authFields = [];
    const authControls = [];
    for (const [n, el] of scoped) {
      if (
        dom.matches(
          el,
          "input, textarea, select, [role=checkbox], [role=switch]",
        )
      )
        authFields.push(n);
      else if (anchors.includes(el)) authControls.push(n);
    }
    return { authFields, authControls };
  }

  // 유지 선택 하나를 다룬다. 같은 문서의 같은 번호와 서명인 요소일 때만 다룬다
  function keep(order, all, attrs, labelOf, shown, labelBox, identity) {
    const el = all[order.n];
    const own = el && attrs(el);
    const same =
      el &&
      (!order.identity || identity(el) === order.identity) &&
      performance.timeOrigin === order.origin &&
      dom.tag(el).toLowerCase() === order.tag &&
      labelOf(el).replace(/\d/g, "") === order.label.replace(/\d/g, "") &&
      Object.keys(own).every(
        (key) => order[key] === undefined || own[key] === order[key],
      ) &&
      shown(el);
    if (!same) return { top: window === window.top, ok: false };
    if (order.op === "markKeep") {
      dom.get(el, "setAttribute").call(el, "data-fos-keep", "");
      return { top: window === window.top, ok: true };
    }
    const checked = on(el);
    // off 는 고르지 않았는데 켜진 동의를 다시 끄려고 켜진 칸의 자리를 찾는다
    if (checked && !order.off)
      return { top: window === window.top, ok: true, checked: true };
    // 숨은 체크 상자는 그 label 을 누른다
    const target = visible(el) ? el : labelBox(el);
    if (!target) return { top: window === window.top, ok: false };
    dom.scroll(target, { block: "center", behavior: "instant" });
    // 여러 줄로 감긴 label 은 전체 상자의 가운데가 글 밖일 수 있어 첫 줄 상자의 가운데를 누른다
    const rects = Array.from(dom.rects(target)).filter(
      (rect) => rect.width > 0 && rect.height > 0,
    );
    const box = rects.length ? rects[0] : dom.box(target);
    const x = box.left + box.width / 2;
    const y = box.top + box.height / 2;
    const top = document.elementFromPoint(x, y);
    const hit =
      Boolean(top) &&
      (top === target ||
        dom.contains(target, top) ||
        top === el ||
        dom.contains(el, top));
    return {
      top: window === window.top,
      ok: hit,
      checked,
      x,
      y,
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
      const box = dom.box(el);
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
      !dom.closest(el, "[aria-hidden=true]") &&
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
        return parts.altered(src, decodeURIComponent(name));
      } catch {
        // EUC-KR 로 적은 이름이나 "50%.png" 처럼 풀 수 없는 이름은 적힌 그대로 쓴다
        return parts.altered(src, name);
      }
    };
    const labelOf = (el) => {
      const image = dom.one(el, "img");
      const typed =
        el.tagName === "INPUT" && ["submit", "button"].includes(el.type)
          ? el.value
          : "";
      const text = ["INPUT", "SELECT", "TEXTAREA"].includes(el.tagName)
        ? typed
        : picture(el)
          ? ""
          : dom.text(el);
      const whole = clean(
        dom.attr(el, "aria-label") ||
          parts.labelText(el) ||
          dom.attr(el, "placeholder") ||
          clean(text) ||
          parts.caption(el) ||
          dom.attr(el, "title") ||
          dom.attr(el, "alt") ||
          (el.tagName === "IMG" && fileName(dom.attr(el, "src"))) ||
          (image &&
            (image.getAttribute("alt") ||
              fileName(image.getAttribute("src")))) ||
          "",
      );
      return parts.shorten(whole, 80);
    };
    // 결제 창의 칸은 넣기 전에 autocomplete 를 끈다. 우리가 바꾼 것을 사이트가 바꾼 칸으로 보지 않게 원래 값으로 비교한다
    const autocompletes = (globalThis.__fosAutocompletes ??= new WeakMap());
    const attrs = (el) => ({
      type: parts.altered(
        dom.attr(el, "type") || "",
        (dom.attr(el, "type") || "").toLowerCase(),
      ),
      name: parts.shorten(dom.attr(el, "name") || "", 40),
      id: parts.shorten(dom.id(el) || "", 40),
      autocomplete: parts.shorten(
        autocompletes.get(el) ?? (dom.attr(el, "autocomplete") || ""),
        40,
      ),
    });
    // 링크가 가는 호스트다. 갈 곳 없이 스크립트로만 움직이는 링크(#none)는 비워 단추처럼 쓰는 것을 알 수 있게 한다
    const host = (href) => {
      if (!href || href.trim().startsWith("#")) return "";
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
        else if (el instanceof HTMLInputElement && el.type === "radio")
          el.checked = false;
        else if (el instanceof HTMLInputElement && el.type !== "button")
          el.value = "";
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
    // 본인 정보를 넣기 전에 남긴다. 화면 읽기가 이 표시로 칸의 값을 가리고 사진을 거절한다(page-element.ts 의 identityFilled).
    // 사이트가 문서를 통째로 다시 쓰면 속성이 사라지므로, 창에 붙어 문서가 바뀌기 전까지 남는 performance 표시도 함께 둔다
    // 간편인증이면 다시 뜬 Control Plane 이 남은 창을 닫게 따로 구분한다. 결제 창은 닫지 않는다
    if (order.op === "markIdentity") {
      document.documentElement.setAttribute(
        "data-fos-identity",
        order.simpleAuth ? "auth" : "",
      );
      performance.mark("data-fos-identity");
      performance.clearMarks("data-fos-simple-auth");
      if (order.simpleAuth) performance.mark("data-fos-simple-auth");
      parts.markChoices(order.gender);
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
            .filter(
              (option) => !option.matches(":disabled") && option.value !== "",
            )
            .slice(0, 30)
            .map((option) => {
              const whole = clean(option.text);
              return parts.shorten(whole, 40);
            });
      }
      return { top: window === window.top, ok: true, options };
    }
    // 켜고 끄는 칸 모두의 지금 켜짐이다. 요약의 개수 상한에 빠지거나 숨은 칸도 센다
    if (order.op === "toggles") {
      const boxes = all.filter(toggle);
      const radio = (el) =>
        el instanceof HTMLInputElement
          ? el.type === "radio"
          : dom.attr(el, "role") === "radio";
      const app = order.app && all.find((el) => identity(el) === order.app);
      const holds = (a, b) => a === b || dom.contains(a, b);
      // 고른 앱을 나타내는 칸인가. 앱 요소와 서로 품거나 이름표로 이어졌거나, 앱 하나의 묶음에 든 하나뿐인 라디오다
      const ofApp = (el) => {
        if (!app) return false;
        const tied = [el, ...(el.labels || [])];
        if (tied.some((each) => holds(each, app) || holds(app, each)))
          return true;
        if (!radio(el)) return false;
        let wrap = dom.parent(el);
        while (wrap && boxes.filter((box) => holds(wrap, box)).length === 1) {
          if (holds(wrap, app)) return true;
          wrap = dom.parent(wrap);
        }
        return false;
      };
      // 라디오가 무엇을 묻는지 알 수 있는 둘레의 글이다. 라디오의 이름표는 "예" 나 "여" 뿐일 때가 많다. 다른 칸까지 품은 자리의 글은 쓰지 않는다
      // 이름표를 빼고 "/" 나 "|" 만 남으면 아직 묻는 글이 아니다. 표의 옆 칸에 있을 수 있어 더 올라가 본다. 너무 길면 잘린 뒤에 "[선택]" 이 있을 수 있어 읽지 못한 것으로 둔다
      const question = (el) => {
        if (!radio(el)) return "";
        const name = dom.attr(el, "name");
        const box = dom.closest(el, "[role=radiogroup]");
        const group = boxes.filter(
          (each) =>
            each === el ||
            (radio(each) &&
              ((name && dom.attr(each, "name") === name) ||
                (box && dom.contains(box, each)))),
        );
        const others = all.filter(
          (each) =>
            !group.includes(each) &&
            dom.matches(
              each,
              "input:not([type=hidden]), select, textarea, [role=checkbox], [role=switch], [role=radio]",
            ),
        );
        // 보이는 이름표를 뺀다. aria-label 은 "성별 남" 처럼 묻는 말까지 담기도 해, 보이는 이름표가 없는 라디오에만 쓴다
        const names = group.map((each) => {
          const seen = (
            each instanceof HTMLInputElement
              ? Array.from(each.labels || [], (label) => dom.text(label))
              : [dom.text(each)]
          )
            .map(clean)
            .filter(Boolean);
          return seen.length ? seen : [labelOf(each)].filter(Boolean);
        });
        // "동의" 를 먼저 빼면 "미동의" 의 앞 글자가 남아 묻는 글로 보인다
        const labels = [...new Set(names.flat())].sort(
          (a, b) => b.length - a.length,
        );
        for (
          let wrap = dom.parent(el);
          wrap && wrap !== document.body;
          wrap = dom.parent(wrap)
        ) {
          if (others.some((each) => holds(wrap, each))) return "";
          if (!group.every((each) => holds(wrap, each))) continue;
          const text = clean(dom.text(wrap));
          // 보이는 이름표를 모르면 남은 글이 묻는 글인지 선택지인지 나누지 못한다
          if (!names.every((own) => own.some((label) => text.includes(label))))
            return "";
          const rest = labels.reduce(
            (left, label) => left.replace(label, ""),
            text,
          );
          if (/[\p{L}\p{N}]/u.test(rest)) return text.length > 120 ? "" : text;
        }
        return "";
      };
      const toggles = boxes.map((el) => ({
        identity: identity(el),
        name: radio(el) ? dom.attr(el, "name") || "" : "",
        question: question(el),
        label: labelOf(el),
        radio: radio(el),
        app: ofApp(el),
        checked: on(el),
      }));
      // 켜진 라디오가 이 앱 하나의 것인가. 같은 이름의 라디오가 둘 이상이고, 앱과 함께 든 가장 작은 묶음에 누를 것이 이 앱뿐이어야 한다
      // "간편인증" 같은 방식의 라디오나 다른 앱의 라디오일 수 있어, 확실하지 않으면 골라지지 않은 것으로 본다
      const appRadio = (el) => {
        if (el === app) return true;
        if (!radio(el)) return holds(app, el);
        const name = dom.attr(el, "name");
        if (!name) return false;
        if (boxes.filter((box) => dom.attr(box, "name") === name).length < 2)
          return false;
        let wrap = el;
        while (wrap && !holds(wrap, app)) wrap = dom.parent(wrap);
        return (
          !!wrap &&
          all.every(
            (each) =>
              each === el ||
              !holds(wrap, each) ||
              holds(each, app) ||
              holds(app, each),
          )
        );
      };
      // 앱이 이미 골라져 있다고 화면이 표시했는가. 정부24 는 고른 앱의 title 을 "선택됨" 으로 바꾼다
      const chosen =
        !!app &&
        (["aria-pressed", "aria-checked", "aria-selected"].some(
          (name) => dom.attr(app, name) === "true",
        ) ||
          (dom.attr(app, "title") || "").trim() === "선택됨" ||
          boxes.some(
            (el, i) => toggles[i].app && toggles[i].checked && appRadio(el),
          ));
      return {
        top: window === window.top,
        ok: true,
        toggles: toggles.filter(
          (entry, index) => !parts.privateChoice(boxes[index], entry.label),
        ),
        chosen,
      };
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
        dom.tag(el).toLowerCase() === order.tag &&
        labelOf(el).replace(/\d/g, "") === order.label.replace(/\d/g, "") &&
        Object.keys(own).every(
          (key) => order[key] === undefined || own[key] === order[key],
        ) &&
        shown(el);
      if (!same) return { top: window === window.top, ok: false };
      dom.scroll(el, { block: "center", behavior: "instant" });
      if (order.op === "focused") {
        const box = dom.box(el);
        return {
          ok:
            document.hasFocus() &&
            document.activeElement === el &&
            !dom.matches(el, ":disabled,input[readonly]") &&
            document.elementFromPoint(
              box.left + box.width / 2,
              box.top + box.height / 2,
            ) === el,
        };
      }
      if (order.op === "box") {
        if (!pictureFits(el)) return { ok: false };
        const box = dom.box(el);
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
        const rect = dom.box(el);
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
              : `active_${active ? dom.tag(active).toLowerCase() : "none"}`,
        };
      }
      const box = dom.box(el);
      const x = box.left + box.width / 2;
      const y = box.top + box.height / 2;
      const top = document.elementFromPoint(x, y);
      return {
        top: window === window.top,
        ok: Boolean(top) && (top === el || dom.contains(el, top)),
        x,
        y,
      };
    }
    const elements = [];
    const entry = (n, el) => {
      const form = dom.get(el, "form");
      const label = labelOf(el);
      const privateChoice = parts.privateChoice(el, label);
      const withheld =
        !order.anchorNumbers &&
        privateChoice &&
        !parts.shownChoiceNames(el, label).length;
      const hideState =
        !order.actionCheck && !order.anchorNumbers && privateChoice;
      return {
        n,
        ...(order.pin
          ? {
              identity: identity(el),
              formIdentity: form ? identity(form) : null,
              readOnly: !!dom.get(el, "readOnly"),
            }
          : {}),
        tag: dom.tag(el).toLowerCase(),
        ...attrs(el),
        role: dom.attr(el, "role") || "",
        label: withheld ? "가린 선택지" : label,
        ...(withheld ? { withheld: true } : {}),
        form: form ? forms.indexOf(form) : -1,
        href: el.tagName === "A" ? host(dom.attr(el, "href")) : "",
        disabled:
          !hideState &&
          (Boolean(dom.get(el, "disabled")) ||
            dom.attr(el, "aria-disabled") === "true"),
        // 숨은 체크 상자는 누르기가 그 label 을 누른다. 판단에는 본인 정보 선택지의 실제 누를 수 있는지를 주지 않는다
        pressable:
          hideState || !parts.blockOf(visible(el) ? el : labelBox(el) || el),
        ...(toggle(el) && !hideState ? { checked: on(el) } : {}),
      };
    };
    // 보이는 요소가 200개를 넘으면 떠 있는 창(대화 상자, 고정 위치)의 요소, 글자 칸, 단추, 링크, 그 밖의 차례로 골라 문서 차례로 담는다.
    // 링크가 많은 화면 끝에 붙은 로그인 창도 판단에 보이게 하려는 것이다. 번호는 문서 차례 그대로다
    // 고른 쪽만 꺼진 단추가 요약에서 빠져도 고른 값을 알 수 있다. 판단 요약에서만 보이는 본인 정보 선택지를 모두 둔다.
    // 실제 조작의 shown 검사는 바꾸지 않는다.
    const visibleAll = Array.from(all.entries()).filter(
      ([, el]) =>
        shown(el) ||
        (!order.actionCheck &&
          !order.anchorNumbers &&
          !dom.closest(el, "[aria-hidden=true]") &&
          parts.visible(el) &&
          parts.privateChoice(el, labelOf(el))),
    );
    const floating = (el) => {
      if (
        dom.closest(
          el,
          "dialog[open], [role=dialog], [role=alertdialog], [aria-modal=true]",
        )
      )
        return true;
      for (
        let node = el;
        node && node !== document.body;
        node = dom.parent(node)
      ) {
        const position = getComputedStyle(node).position;
        if (position === "fixed" || position === "sticky") return true;
      }
      return false;
    };
    // 체크 상자와 스위치는 입력 칸과 같은 차례다. 링크가 많은 로그인 화면에서 유지 선택이 링크보다 먼저 빠지지 않게 하려는 것이다
    const kind = (el) =>
      ["INPUT", "TEXTAREA", "SELECT"].includes(el.tagName) ||
      ["checkbox", "switch"].includes(dom.attr(el, "role"))
        ? 0
        : el.tagName === "BUTTON" || dom.attr(el, "role") === "button"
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
        (target) =>
          target === el || dom.contains(target, el) || dom.contains(el, target),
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
        ].includes(dom.tag(el)) ||
        dom.get(el, "isContentEditable")
      )
        return "";
      if (
        !Array.from(dom.get(el, "childNodes")).some(
          (node) => node.nodeType === Node.TEXT_NODE && node.textContent.trim(),
        )
      )
        return "";
      if (
        !visible(el) ||
        dom.closest(el, "[aria-hidden=true]") ||
        parts.insidePrivateChoice(el)
      )
        return "";
      const whole = clean(
        Array.from(dom.get(el, "childNodes"))
          .filter((node) => node.nodeType === Node.TEXT_NODE)
          .map((node) => node.textContent)
          .join(" "),
      );
      return parts.shorten(parts.maskedChoices(whole), 200);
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
      for (const el of [box, ...dom.all(box, "*")]) {
        if (texts.length >= 30) break;
        if (taken.has(el)) continue;
        taken.add(el);
        const text = textOf(el);
        const holder = dom.closest(el, ELEMENTS);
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
      const holder = dom.closest(el, ELEMENTS);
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
      title: parts.shorten(clean(document.title), 200),
      timeOrigin: performance.timeOrigin,
      texts,
      elements,
      frames,
      // 읽기 식의 요소 번호가 가리킨 요소의 이 요약 번호다. 요약 요소가 아니면 -1 이다. 간편인증 카드 요청이 비서가 적은 요소를 찾는 데 쓴다
      ...(order.authRefs || order.anchorNumbers
        ? authFields(order, refs, visibleAll)
        : {}),
      refs: refs.map(({ ref, el }) => ({ ref, n: all.indexOf(el) })),
    };
  }
};

/** 화면의 격리된 실행 공간에 보내는 함수 글이다. 공통 판정(screen-parts.ts)을 함께 넣는다. */
export const loginScreenSource = `(command) => {
  const parts = (${screenParts.toString()})();
  parts.cuts.tail = command?.tail ?? 0;
  const answer = (${loginScreen.toString()})(command, parts);
  return parts.cuts.tail ? { ...answer, cuts: [...parts.cuts.found.values()] } : answer;
}`;

/** 명령 하나를 돌리는 식이다. */
export function loginScreenExpression(command: unknown = null): string {
  return `(${loginScreenSource})(${JSON.stringify(command)})`;
}
