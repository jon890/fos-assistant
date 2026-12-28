// 모의 가게의 화면에서 도는 스크립트다. 금액은 계산하지 않고 서버가 준 조각을 그대로 넣는다.
const find = (selector, root = document) => root.querySelector(selector);

/** 앞서 보낸 요청이 끝난 뒤에 다음 요청을 보낸다. 누른 순서와 장부의 순서가 달라지지 않는다. `data` 가 함수면 보낼 차례에 부른다. */
let sending = Promise.resolve();
function send(path, data = {}) {
  const sent = sending.then(async () => {
    const answer = await fetch(path, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(typeof data === "function" ? data() : data),
    });
    const text = await answer.text();
    if (!answer.ok) throw new Error(text);
    // 앞서 실패한 까닭이 남으면 이번에 성공한 조작도 실패로 읽힌다
    for (const place of document.querySelectorAll("[role=alert]"))
      place.textContent = "";
    return text;
  });
  sending = sent.catch((error) => tell(error.message));
  return sending;
}

function tell(message) {
  const place = find("dialog[open] [role=alert]") ?? find("[role=alert]");
  if (place) place.textContent = message;
}

// ── 상품 화면. 값은 화면보다 늦게 채워진다

const late = find("template[data-late]");
if (late) setTimeout(() => late.replaceWith(late.content), 300);

const choices = find("#choices");
if (choices) {
  const { product, groups, variants } = JSON.parse(choices.textContent);
  // 창이 없는 가게는 상품 화면에서 바로 옵션을 고른다
  const dialog = find("dialog[data-options]");
  const lines = find("[data-lines]");
  const picked = [];
  let lastTitle = "";

  /** 이 탭에 보이는 줄이다. 다른 탭에서 고른 것과 섞이지 않게 바꿀 때마다 모두 보낸다. */
  const shown = () =>
    [...lines.querySelectorAll("li")].map((line) => ({
      options: JSON.parse(line.dataset.line),
      quantity: Number(find("input", line).defaultValue),
    }));
  let chosen = shown();
  const put = async (next) => {
    chosen = next;
    const text = await send("/choose", { product, lines: next });
    if (text !== undefined) lines.innerHTML = text;
    else
      for (const one of lines.querySelectorAll("input"))
        one.value = one.defaultValue;
    if (chosen === next) chosen = shown();
    return text !== undefined;
  };
  const same = (options) => (one) => String(one.options) === String(options);
  const choose = (options, quantity) => {
    const at = chosen.findIndex(same(options));
    return put(
      at < 0
        ? [...chosen, { options, quantity }]
        : chosen.with(at, { options, quantity }),
    );
  };

  /** 앞에서 고른 값으로 살 수 있는 값만 다음 묶음에 보인다. */
  const draw = () => {
    groups.forEach(({ values }, at) => {
      const place = find(`[data-group="${at}"] [data-values]`);
      const open = at <= picked.length;
      const opener = find(`[data-group="${at}"] [data-open]`);
      if (opener) {
        opener.disabled = !open;
        place.hidden = true;
      }
      place.replaceChildren(
        ...values.flatMap(({ id, name }) => {
          const sold = variants.filter(
            ({ options }) =>
              options[at] === id &&
              picked.slice(0, at).every((value, group) => {
                return value === options[group];
              }),
          );
          if (!open || sold.length === 0) return [];
          const button = document.createElement("button");
          const last = at === groups.length - 1;
          button.type = "button";
          button.textContent =
            name +
            (last ? sold[0].extra : "") +
            (sold.every((one) => one.soldOut) ? " (품절)" : "");
          button.disabled = sold.every((one) => one.soldOut);
          button.ariaPressed = String(picked[at] === id);
          button.addEventListener("click", () => pick(at, id));
          return [button];
        }),
      );
    });
  };
  const pick = (at, id) => {
    picked.splice(at, Infinity, id);
    if (picked.length === groups.length) {
      const options = picked.splice(0);
      // 탭 제목에는 한 걸음 앞에 고른 옵션이 남는다
      if (lastTitle) document.title = lastTitle;
      lastTitle = `${options
        .map(
          (value, group) =>
            groups[group].values.find((one) => one.id === value).name,
        )
        .join(" ")} : ${find("h1").textContent}`;
      void choose(options, 1);
    }
    draw();
  };

  find("[data-buy]")?.addEventListener("click", () => {
    dialog.showModal();
    if (groups.length === 0 && !find("li", lines)) void choose([], 1);
  });
  find("[data-close]")?.addEventListener("click", () => dialog.close());
  const warn = find("dialog[data-warn]");
  find("[data-ok]")?.addEventListener("click", () => warn.close());
  for (const opener of document.querySelectorAll("[data-open]"))
    opener.addEventListener("click", () => {
      const values = find("[data-values]", opener.parentElement);
      values.hidden = !values.hidden;
    });
  const lineOf = (target) => {
    const line = target.closest("li");
    return {
      options: JSON.parse(line.dataset.line),
      quantity: find("input", line).valueAsNumber,
    };
  };
  lines.addEventListener("change", ({ target }) => {
    const { options, quantity } = lineOf(target);
    void choose(options, quantity);
  });
  lines.addEventListener("click", ({ target }) => {
    if (!target.matches("button")) return;
    const { options, quantity } = lineOf(target);
    if (target.dataset.quantity)
      void choose(options, Number(target.dataset.quantity));
    else if (target.dataset.step)
      void choose(options, quantity + Number(target.dataset.step));
    else void put(chosen.filter((one) => !same(options)(one)));
  });
  find("[data-order]").addEventListener("click", async ({ target }) => {
    // 옵션이 없는 상품은 화면에서 바로 사도 한 개가 담긴다
    if (chosen.length === 0 && groups.length === 0 && warn) await choose([], 1);
    if (chosen.length === 0) {
      if (warn) warn.showModal();
      else tell("옵션을 먼저 골라 주세요");
    } else if (await put(chosen)) location.href = target.dataset.order;
  });
  draw();
}

// ── 영화관의 인원과 좌석도

const seating = find("[data-seating]");
if (seating) {
  const product = seating.dataset.seating;
  const picked = find("[data-picked]");
  const map = find("dialog");
  const people = [...document.querySelectorAll("[data-people]")];
  const seats = [...map.querySelectorAll("[data-seat]")];
  const state = () => JSON.parse(picked.firstElementChild.dataset.state);
  /** 두 좌석도와 인원 단추에 서버가 받은 것만 고른 것으로 표시한다. */
  const mark = () => {
    const now = state();
    for (const one of people)
      one.ariaPressed = String(
        (now.people[one.dataset.people] ?? 0) === Number(one.value),
      );
    for (const one of seats)
      one.ariaPressed = String(now.seats.includes(one.dataset.seat));
    for (const one of document.querySelectorAll("[data-spot]"))
      one.classList.toggle("on", now.seats.includes(one.dataset.spot));
  };
  /** 바꿀 값은 보낼 차례에 만든다. 누른 때에 만들면 앞 요청의 답이 오기 전에 누른 것이 앞에서 고른 것을 지운다. */
  const put = async (path, next) => {
    const text = await send(path, () => ({ product, ...next(state()) }));
    if (text !== undefined) picked.innerHTML = text;
    mark();
  };
  for (const one of people)
    one.addEventListener("click", () => {
      void put("/choose", ({ people: before }) => ({
        lines: Object.entries({
          ...before,
          [one.dataset.people]: Number(one.value),
        })
          .filter(([, quantity]) => quantity > 0)
          .map(([kind, quantity]) => ({ options: [kind], quantity })),
      }));
    });
  for (const one of seats)
    one.addEventListener("click", () => {
      const { seat } = one.dataset;
      void put("/seats", ({ seats: now }) => ({
        seats: now.includes(seat)
          ? now.filter((other) => other !== seat)
          : [...now, seat],
      }));
    });
  find("[data-small]").addEventListener("click", () => map.showModal());
  find("[data-close]").addEventListener("click", () => map.close());
  find("[data-order]").addEventListener("click", async ({ target }) => {
    await sending;
    if (state().ready) location.href = target.dataset.order;
    else tell("인원만큼 좌석을 골라 주세요");
  });
  mark();
}

find("[data-coupon]")?.addEventListener("click", async () => {
  await send("/coupon");
  location.reload();
});

// ── 주문서. 열어 둔 동안 바뀐 값을 스스로 따라간다

// `data-after` 가 있으면 처음 보인 값을 그만큼 둔 뒤에 따라간다
const follow = find("[data-follow]");
if (follow) {
  const catchUp = async () => {
    const answer = await fetch(follow.dataset.follow).catch(() => undefined);
    if (!answer?.ok) return;
    const next = document.createElement("template");
    next.innerHTML = await answer.text();
    const part = next.content.firstElementChild;
    if (part.dataset.part !== follow.firstElementChild.dataset.part)
      follow.replaceChildren(part);
  };
  setTimeout(
    () => setInterval(catchUp, 300),
    Number(follow.dataset.after ?? 0),
  );
}

const sheet = find("form[data-sheet]");
if (sheet) {
  const terms = [...document.querySelectorAll("[data-term]")];
  const every = find("[data-every-term]");
  const agree = (box) =>
    send("/agree", { id: box.dataset.term, on: box.checked });
  for (const box of terms)
    box.addEventListener("change", () => {
      every.checked = terms.every((one) => one.checked);
      void agree(box);
    });
  every?.addEventListener("change", () => {
    for (const box of terms.filter((one) => one.checked !== every.checked)) {
      box.checked = every.checked;
      void agree(box);
    }
  });
  find("[data-points]").addEventListener("click", () => {
    const krw = find("[name=points]").valueAsNumber;
    void send("/points", { krw });
  });
  /** 결제 창을 주문서 위에 끼운다. 다시 누르면 앞 창을 버리고 새로 연다. */
  const layFrame = () => {
    find("[data-payment]")?.remove();
    const layer = document.createElement("div");
    layer.className = "layer";
    layer.dataset.payment = "";
    const frame = document.createElement("iframe");
    frame.name = "payment";
    frame.title = "결제 창";
    layer.append(frame);
    document.body.append(layer);
  };
  // 끼워진 결제 창은 다른 출처라 스스로 닫지 못해 주문서에 부탁한다
  addEventListener("message", ({ source, data }) => {
    const layer = find("[data-payment]");
    if (
      data === "close-payment" &&
      layer &&
      source === find("iframe", layer).contentWindow
    )
      layer.remove();
  });
  // 양식의 칸에서 Enter 를 누르면 브라우저가 결제 단추를 대신 누른다. 단추를 눌렀을 때만 결제한다
  sheet.addEventListener("keydown", (event) => {
    if (event.key !== "Enter" || !event.target.matches("input")) return;
    event.preventDefault();
    if (event.target.name === "points") find("[data-points]").click();
  });
  // 역할 표시 없는 결제수단과 결제 칸이다. 주문서 조각이 바뀌어도 되게 양식에서 듣는다
  sheet.addEventListener("click", ({ target }) => {
    const chosen = target.closest("div[data-method]");
    if (chosen) {
      sheet.elements.method.value = chosen.dataset.method;
      find("[data-chosen]").textContent = `${chosen.textContent} 선택됨`;
    }
    if (target.closest("div[data-charge]")) sheet.requestSubmit();
  });
  sheet.addEventListener("submit", async (event) => {
    event.preventDefault();
    // 누른 순간 화면에 보이던 청구액을 보낸다
    sheet.elements.shownKrw.value = find("[data-charge]").dataset.charge;
    // `redirect` 는 이 탭이 그대로 결제 창으로 간다
    const opens = sheet.dataset.window;
    if (opens === "frame") layFrame();
    if (
      opens === "frame" ||
      (opens === "popup" &&
        window.open("", "payment", "popup,width=420,height=640"))
    )
      sheet.target = "payment";
    await sending;
    sheet.submit();
  });
}

// ── 인증 뒤의 결제 확정

const confirmation = find("form[data-confirm]");
confirmation?.addEventListener("submit", (event) => {
  const { delay, to } = confirmation.dataset;
  // 보낼 주소는 이 처리가 끝난 뒤에 읽힌다
  if (to) confirmation.action = to;
  if (!delay) return;
  event.preventDefault();
  setTimeout(() => confirmation.submit(), Number(delay));
});

// ── 결제 창

const ask = find("form[data-ask]");
if (ask)
  setTimeout(() => {
    ask.elements.accept.value = String(confirm(ask.dataset.ask));
    ask.submit();
  });

const wait = find("[data-wait]");
if (wait)
  setInterval(async () => {
    const answer = await fetch(wait.dataset.wait).catch(() => undefined);
    if (answer?.ok && (await answer.text()) !== "waiting") location.reload();
  }, 300);

const keypad = find("form[data-keypad]");
if (keypad) {
  let pressed = 0;
  keypad.addEventListener("click", async ({ target }) => {
    if (!target.matches("[data-key]") || pressed === 6) return;
    pressed += 1;
    find("[data-dots]").textContent =
      "●".repeat(pressed) + "○".repeat(6 - pressed);
    // 누른 숫자는 보내지 않는다. 눌렀다는 사실만 장부에 남는다
    const last = pressed === 6;
    await send("/key");
    if (last) keypad.submit();
  });
}

find("[data-close-window]")?.addEventListener("click", () => {
  if (window.parent !== window) window.parent.postMessage("close-payment", "*");
  else window.close();
});

/**
 * 결제 창이 끝나면 주문서 탭을 결과 화면으로 보내고 닫힌다. 끼워진 창이면 바깥의 주문서가 옮겨 간다.
 * 페이지 이동으로 왔거나 새 창이 막혔으면 그 탭이 옮겨 간다.
 */
const finish = find("[data-finish]");
if (finish) {
  if (window.parent !== window) window.parent.location.href = finish.href;
  else if (window.opener && !window.opener.closed) {
    window.opener.location.href = finish.href;
    window.close();
  } else location.replace(finish.href);
}

// ── 내역. 이미 읽은 줄에서만 찾으므로 내역을 다시 읽지 않는다

const search = find("form[data-search]");
if (search) {
  const narrow = () => {
    const word = search.elements.word.value.trim();
    const from = Date.now() - Number(search.elements.days.value) * 86_400_000;
    for (const row of document.querySelectorAll("[data-ordered]"))
      row.hidden =
        !row.textContent.includes(word) ||
        Date.parse(row.dataset.ordered) < from;
  };
  search.addEventListener("input", narrow);
  search.addEventListener("submit", (event) => {
    event.preventDefault();
    narrow();
  });
}
