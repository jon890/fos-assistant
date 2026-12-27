import { sha256Hex } from "../server/protocol.ts";

// 「내 브라우저」 탭의 로그인 칸 모양을 읽는다(docs/features/browser/in-chat-login/design.md 의 「PR1 로그인 화면 판정」).
// CDP Runtime.evaluate 의 식으로 격리된 실행 공간(Page.createIsolatedWorld)에서 돈다. 칸의 값, 화면 글, 칸 이름을 돌려주지 않는다.
// 돌려주는 것은 최상위 주소, 문서가 열린 시각(performance.timeOrigin), 보이는 칸의 종류와 빈 칸인지, aria-invalid 표시, 새 비밀번호 표시다.
// 칸 번호(n)는 보이는 글자 칸의 문서 차례다. command 가 있으면 읽은 뒤 같은 차례로 칸을 다시 찾아 종류가 같을 때만 다룬다.
// 초점 주기(focus)와 그 칸 양식의 제출 단추 가운데 좌표 찾기(submit), 칸 비우기(clear)다. 글자는 서버가 CDP 로 넣는다.
// 초점을 주면 문서에 우리가 넣은 표시(data-fos-login)를 남기고 marked 로 돌려준다. Control Plane 이 다시 뜬 뒤 남은 로그인 탭을 찾는 데 쓴다.
// watch 는 원격 화면의 제출 감지를 건다. 값을 돌려주지 않고 바인딩으로만 보낸다.
// passwordField 는 하나뿐인 비밀번호 칸을 알아볼 정보다. 서비스 밖으로는 passwordFieldHash 를 거친 해시만 나간다.
// digest 는 화면 요약을 읽는 함수(login-screen.ts)이고 watch 만 쓴다.
export const loginForm = (command, digest = undefined) => {
  const TEXT_TYPES = [
    "",
    "text",
    "email",
    "tel",
    "number",
    "password",
    "search",
    "url",
  ];
  const USERNAME_AUTOCOMPLETE = /(^|\s)(username|email|webauthn)(\s|$)/i;
  const CODE_AUTOCOMPLETE = /(^|\s)one-time-code(\s|$)/i;
  // 아이디 칸의 이름 규칙이다. 칸 이름, name, id, placeholder 에서 본다
  const USERNAME_NAME =
    /아이디|이메일|휴대폰\s*번호|e-?mail|user\s*(name|id)?|login|identifier|account|\bid\b/i;
  // 인증번호 칸의 이름 규칙이다. 비밀번호, 카드 번호, 보안코드 이름의 칸은 들지 않는다(설계 DECISION21)
  const CODE_NAME =
    /인증\s*번호|인증\s*코드|확인\s*코드|verification\s*code|security\s*code\s*sent|\botp\b/i;
  const NOT_CODE_NAME =
    /비밀번호|카드|보안\s*코드|유효\s*기간|\bcvc\b|\bcvv\b|password|card/i;
  const visible = (el) => {
    const box = el.getBoundingClientRect();
    if (box.width <= 0 || box.height <= 0) return false;
    const style = getComputedStyle(el);
    return (
      style.visibility !== "hidden" && style.display !== "none" && !el.disabled
    );
  };
  const nameOf = (el) => {
    const byId = el.id
      ? document.querySelector(`label[for="${CSS.escape(el.id)}"]`)
      : null;
    const wrap = el.closest("label");
    return [
      el.getAttribute("aria-label"),
      byId && byId.textContent,
      wrap && wrap.textContent,
      el.getAttribute("placeholder"),
      el.getAttribute("name"),
      el.id,
    ]
      .filter(Boolean)
      .join(" ")
      .slice(0, 300);
  };
  const MARK = "data-fos-login";
  // 비밀번호 칸을 알아볼 정보다. 아이디 없는 제출이 앞 제출과 같은 칸인지, 2차 비밀번호나 PIN 칸인지 받는 쪽이 가리게 제출 감지가 값과 함께 보낸다.
  // name 과 id 가 없으면 칸의 이름표 글을 쓰고, 그것도 없으면 빈 글이다
  const fieldOf = (el) => {
    const own = [el.getAttribute("name") || "", el.id];
    const label = own.some(Boolean) ? "" : nameOf(el).trim();
    if (!label && !own.some(Boolean)) return "";
    const rest = ["autocomplete", "inputmode", "maxlength"].map(
      (each) => el.getAttribute(each) || "",
    );
    return JSON.stringify(
      [...own, label, ...rest].map((each) => each.slice(0, 300)),
    );
  };
  // 판단한 화면의 비밀번호 칸에서 낸 값인지 비교할 글이다. 받는 쪽이 화면 요약으로 같은 해시를 만들게, 칸의 이름표와 속성도 같은 요약(digest)에서
  // 읽는다. 요약에서 그 칸을 하나로 고르지 못하거나 이름표와 속성이 모두 비었으면 빈 글이다
  const screenOf = (el) => {
    const read = (key) => (el.getAttribute(key) || "").slice(0, 40);
    let fields = [];
    try {
      fields = digest(null).elements.filter(
        (each) =>
          each.type === "password" &&
          each.name === read("name") &&
          each.id === el.id.slice(0, 40) &&
          each.autocomplete === read("autocomplete"),
      );
    } catch {
      // 요약을 읽지 못해도 낸 값은 알린다. 받는 쪽이 판단하지 못한 화면의 값으로 다룬다
    }
    if (fields.length !== 1) return "";
    const { label, name, id, autocomplete } = fields[0];
    const field = [label, name, id, autocomplete];
    return field.some(Boolean)
      ? [location.origin + location.pathname, ...field].join("\n")
      : "";
  };
  // 원격 화면으로 사람이 로그인할 때의 제출 감지다(설계 「PR2 저장」 의 원격 화면 예외). 양식 제출, 단추 누르기, 칸에서 Enter 를 볼 때마다 칸을
  // 다시 읽어, 판정 표의 CREDENTIALS 조건(비밀번호 칸 하나, 새 비밀번호 표시 없음, 아이디 칸은 없거나 하나, 다른 글자 칸 없음)에 맞을 때만 아이디와
  // 비밀번호 값을 같은 격리 공간에만 연 바인딩으로 보낸다. 페이지 스크립트는 그 바인딩을 부르지 못한다. 최상위 문서에서만 보내고, 첫 줄에 그 문서의
  // 주소를 붙여 서버가 로그인 호스트에서 제출한 값만 받게 한다(외부 로그인으로 옮겨 간 다른 호스트의 값을 받지 않는다).
  const watch = (binding, scan) => {
    if (typeof window[binding] !== "function" || window !== window.top)
      return { ok: false };
    window.__fosLoginWatch?.abort();
    const controller = (window.__fosLoginWatch = new AbortController());
    const listen = (event, f) =>
      document.addEventListener(event, f, {
        capture: true,
        signal: controller.signal,
      });
    // 사람이 원격 화면으로 넣는 칸에도 우리가 넣은 표시를 남겨, Control Plane 이 다시 뜬 뒤 점검이 이 로그인 탭을 닫게 한다
    const mark = () =>
      document.documentElement &&
      document.documentElement.setAttribute(MARK, "");
    mark();
    listen("input", mark);
    const send = () => {
      const { inputs, kinds, state } = scan();
      const count = (kind) => kinds.filter((each) => each === kind).length;
      // 보안 키패드처럼 읽기 전용인 비밀번호 칸은 값을 읽지 않는다. 뒤이은 2차 비밀번호를 로그인 비밀번호로 받지 않게 그런 칸을 채웠다고만 알린다.
      // 비어 있으면 아직 쓰지 않은 칸이다. 키패드 화면에서 다른 로그인 방법으로 옮겨 가는 단추를 누른 때라 알리지 않는다
      const unread = Array.from(
        document.querySelectorAll('input[type="password" i]'),
      ).filter((el) => el.readOnly && el.value !== "" && visible(el));
      if (count("password") === 0 && unread.length > 0) {
        if (typeof window[binding] === "function")
          window[binding](
            `${location.href}\n${JSON.stringify({ unread: true })}`,
          );
        return;
      }
      if (
        state.newPassword ||
        count("password") !== 1 ||
        count("code") > 0 ||
        count("text") > 0 ||
        count("username") > 1
      )
        return;
      const passwordInput = inputs[kinds.indexOf("password")];
      const password = passwordInput.value;
      const user = kinds.indexOf("username");
      // 서버가 켜고 표시(data-fos-keep)를 남긴 유지 선택이 있으면 주소 다음 줄에 제출할 때의 켜짐을 붙인다(login-keep 설계의 원격 화면 길).
      // 사람이 원격 화면에서 끌 수 있으므로 제출할 때 다시 읽는다. 표시가 없으면 줄을 붙이지 않는다
      const kept = document.querySelector("[data-fos-keep]");
      const on =
        kept &&
        (kept.checked === true ||
          Element.prototype.getAttribute.call(kept, "aria-checked") === "true");
      const keepLine = kept ? `keep:${on ? 1 : 0}\n` : "";
      const values = JSON.stringify({
        username: user >= 0 ? inputs[user].value : "",
        password,
        field: fieldOf(passwordInput),
        screen: screenOf(passwordInput),
      });
      if (password && typeof window[binding] === "function")
        window[binding](`${location.href}\n${keepLine}${values}`);
    };
    listen("submit", send);
    listen("click", (event) => {
      const target = event.target instanceof Element ? event.target : null;
      if (
        target &&
        Element.prototype.closest.call(
          target,
          "button, input[type=submit], input[type=image], [role=button]",
        )
      )
        send();
    });
    listen(
      "keydown",
      (event) =>
        event.key === "Enter" &&
        event.target instanceof HTMLInputElement &&
        send(),
    );
    return { ok: true };
  };
  // 보이는 글자 칸과 그 종류, 돌려줄 상태다. 제출 감지는 누를 때마다 다시 읽는다
  const scan = () => {
    const inputs = Array.from(document.querySelectorAll("input")).filter(
      (el) =>
        TEXT_TYPES.includes((el.getAttribute("type") || "").toLowerCase()) &&
        !el.readOnly &&
        visible(el),
    );
    const kinds = inputs.map((el) => {
      const type = (el.getAttribute("type") || "").toLowerCase();
      const autocomplete = el.getAttribute("autocomplete") || "";
      const name = nameOf(el);
      if (type === "password") return "password";
      if (
        CODE_AUTOCOMPLETE.test(autocomplete) ||
        (CODE_NAME.test(name) && !NOT_CODE_NAME.test(name))
      )
        return "code";
      if (
        type === "email" ||
        USERNAME_AUTOCOMPLETE.test(autocomplete) ||
        USERNAME_NAME.test(name)
      )
        return "username";
      return "text";
    });
    // 아이디 표시가 없으면 첫 비밀번호 칸 앞의 가장 가까운 글자 칸을 아이디 칸으로 본다
    const firstPassword = kinds.indexOf("password");
    if (firstPassword > 0 && !kinds.includes("username")) {
      for (let i = firstPassword - 1; i >= 0; i--) {
        if (kinds[i] === "text") {
          kinds[i] = "username";
          break;
        }
      }
    }
    const state = {
      url: location.href,
      marked: document.documentElement.hasAttribute(MARK),
      top: window === window.top,
      timeOrigin: performance.timeOrigin,
      newPassword: inputs.some((el) =>
        /new-password/i.test(el.getAttribute("autocomplete") || ""),
      ),
      fields: inputs.map((el, n) => ({
        n,
        kind: kinds[n],
        empty: el.value === "",
        invalid: el.getAttribute("aria-invalid") === "true",
      })),
    };
    return { inputs, kinds, state };
  };
  if (command && command.op === "watch") return watch(command.binding, scan);
  const { inputs, kinds, state } = scan();
  if (command?.op === "basic")
    return inputs.map((el, index) => [el, kinds[index]]);
  if (command?.op === "passwordField") {
    const passwords = inputs.filter((_, n) => kinds[n] === "password");
    return passwords.length === 1 ? fieldOf(passwords[0]) : "";
  }
  if (!command) return state;
  const find = (n, kind) =>
    Number.isInteger(n) && inputs[n] && (!kind || kinds[n] === kind)
      ? inputs[n]
      : null;
  if (command.op === "focus") {
    const el = find(command.n, command.kind);
    if (!el) return { ...state, ok: false };
    document.documentElement.setAttribute(MARK, "");
    el.scrollIntoView({ block: "center" });
    el.focus();
    // 이미 있던 글은 고른 채로 두어 넣는 글자가 바꾸게 한다
    el.select();
    return { ...state, ok: document.activeElement === el };
  }
  if (command.op === "submit") {
    const el = find(command.n, null);
    if (!el) return { ...state, ok: false };
    const scope = el.form || el.closest("form");
    const button = scope
      ? Array.from(
          // 양식 안의 칸 이름이 querySelectorAll 이면 scope.querySelectorAll 이 그 칸이라 원형의 함수를 부른다
          Element.prototype.querySelectorAll.call(
            scope,
            "button, input[type=submit], input[type=image]",
          ),
        ).find(
          (each) =>
            visible(each) &&
            (each.tagName !== "BUTTON" ||
              (each.getAttribute("type") || "submit").toLowerCase() ===
                "submit"),
        )
      : null;
    if (!button) {
      el.focus();
      return { ...state, ok: document.activeElement === el, enter: true };
    }
    button.scrollIntoView({ block: "center" });
    const box = button.getBoundingClientRect();
    return {
      ...state,
      ok: true,
      enter: false,
      x: box.left + box.width / 2,
      y: box.top + box.height / 2,
    };
  }
  if (command.op === "clear") {
    const setter = Object.getOwnPropertyDescriptor(
      HTMLInputElement.prototype,
      "value",
    ).set;
    let cleared = 0;
    for (const el of inputs) {
      const kind = kinds[inputs.indexOf(el)];
      if (!(command.kinds || []).includes(kind) || el.value === "") continue;
      setter.call(el, "");
      el.dispatchEvent(new Event("input", { bubbles: true }));
      cleared++;
    }
    return { ...state, ok: true, cleared };
  }
  return { ...state, ok: false };
};

// 같은 비밀번호 칸인지 비교할 해시다. 원격 화면의 제출 감지와 카드 제출이 함께 쓴다. 알아볼 정보가 없는 칸이면 undefined 다
export const passwordFieldHash = (field: string) =>
  field ? sha256Hex(field) : undefined;
