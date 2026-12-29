import { filledValues } from "../act/filled-values.ts";
import { setTimeout as pause } from "node:timers/promises";
import { check, invoke, LoginPage, type ElementInfo } from "./login-page.ts";
import { loginForm, passwordFieldHash } from "./login-form.ts";
import { loginScreenSource } from "./login-screen.ts";
import { LoginBytes, type Picked } from "./login-request.ts";
import { sha256Hex } from "../server/protocol.ts";
import { ScreenFailure } from "../server/sites.ts";
import { typeText } from "../act/text-input.ts";

const textTypes = ["", "text", "number", "tel"];
export const authValueField = (el: ElementInfo) =>
  el.tag === "select" ||
  (el.tag === "input" &&
    [...textTypes, "email", "search", "url", "password"].includes(el.type));
/** 계좌번호를 넣을 수 있는 보통 글 칸인가. */
export const numberField = (el: ElementInfo) =>
  el.tag === "input" && textTypes.includes(el.type) && !el.readOnly;
const pressable = (el: ElementInfo) =>
  ["a", "button", "summary"].includes(el.tag) ||
  (el.tag === "input" &&
    ["button", "submit", "image", "radio"].includes(el.type)) ||
  (!["input", "textarea", "select"].includes(el.tag) &&
    ["link", "button", "tab", "option", "radio"].includes(el.role));
const toggle = (el: ElementInfo) =>
  el.type === "checkbox" || ["checkbox", "switch"].includes(el.role);

export async function press(page: LoginPage) {
  await page.verify();
  const el = page.find(page.request.target);
  check(pressable(el));
  await page.click(el);
  return { pressed: true };
}

export async function keep(
  page: LoginPage,
  target: Picked,
  dialog = false,
  consent = false,
  off = false,
) {
  await page.verify();
  const el = page.find(target);
  check(dialog ? pressable(el) : toggle(el));
  const before = await page.command(el, "keep", { off });
  if (before.checked !== off) return { before: !off, after: !off };
  let response: Promise<unknown> | undefined;
  let accepted = true;
  const opened = ({ type }: { type: string }) => {
    accepted = type === "alert";
    response = page.session
      .send("Page.handleJavaScriptDialog", { accept: accepted })
      .catch(() => {});
  };
  await page.session.send("Page.enable");
  const deadline = AbortSignal.timeout(2500);
  const stop = () => void page.drop().catch(() => {});
  page.keeping.add(page.request.tabId);
  page.session.on("Page.javascriptDialogOpening", opened);
  deadline.addEventListener("abort", stop, { once: true });
  try {
    await page.click(el, before);
    await response;
    if (deadline.aborted) throw new ScreenFailure("timeout");
  } catch (error) {
    if (deadline.aborted) throw new ScreenFailure("timeout");
    throw error;
  } finally {
    deadline.removeEventListener("abort", stop);
    page.session.off("Page.javascriptDialogOpening", opened);
    page.keeping.delete(page.request.tabId);
  }
  if (dialog) return { before: false, after: accepted };
  await page.verify();
  const after = await page.command(page.find(el), "keep");
  if (!consent && after.checked) await page.command(el, "markKeep");
  return { before: off, after: !!after.checked };
}

type Toggle = {
  identity: string;
  label: string;
  checked: boolean;
  radio: boolean;
  app: boolean;
  name: string;
  question: string;
};

/**
 * 라디오의 번호다. 새로 연 문서에서도 같도록 이름과 둘레의 글로 만든다. 같은 것이 둘이면 비서가 고른 것을 하나로 정하지 못해 번호를 주지 않는다.
 * 묻는 글을 읽지 못한 것도 번호를 주지 않는다. "예" 만 보고는 선택 동의인지 알 수 없어 사람이 화면에서 본다.
 */
function radioId(radio: Toggle, all: Toggle[]) {
  if (!radio.question || !radio.label) return undefined;
  const key = (t: Toggle) => JSON.stringify([t.name, t.label, t.question]);
  const own = key(radio);
  return all.filter((t) => t.radio && key(t) === own).length === 1
    ? "r" + sha256Hex(own).slice(0, 12)
    : undefined;
}

async function readToggles(
  page: LoginPage,
  app: string | undefined,
): Promise<{ toggles: Toggle[]; chosen: boolean }> {
  const read = await invoke(
    page.session,
    page.target.context,
    loginScreenSource,
    { op: "toggles", app },
  );
  check(read?.ok);
  return read;
}

const toggles = async (page: LoginPage) => {
  const gender = page.request.fields.find((field) => field.kind === "gender");
  return (await readToggles(page, page.request.app?.identity)).toggles.filter(
    (toggle) =>
      toggle.identity !== gender?.identity &&
      toggle.identity !== gender?.alternate?.identity,
  );
};

/**
 * 비서가 고르지 않은 동의가 켜졌으면 다시 끈다. 앱이나 필수 칸, "전체 동의" 를 누르거나 값을 넣으면 선택 동의까지 켜는 사이트가 있다.
 * 끌 수 없거나 끄면 고른 동의까지 꺼지면 그 칸들의 이름을 돌려준다. 빈 값이면 고른 동의만 켜져 있다.
 * 사이트가 스스로 고른 라디오는 끌 수 없다. 성별처럼 켜진 채 보내도 되는 칸인지는 비서가 정하게 번호를 주고, 그 번호를 적어 다시 부르면 받아들인다.
 *
 * @param before 앱과 동의를 누르기 전의 켜짐. 처음부터 켜져 있던 칸은 사이트의 기본값이라 끄지 않는다
 */
async function undoUnpicked(
  page: LoginPage,
  agree: Picked[],
  before: Toggle[],
) {
  const picked = new Set(agree.map((term) => term.identity));
  const accepted = page.request.radios ?? [];
  const known = new Set(before.map((t) => t.identity));
  const kept = before.filter((t) => t.checked);
  const initial = (t: Toggle) =>
    known.has(t.identity)
      ? kept.some((k) => k.identity === t.identity)
      : // 다시 그려진 칸은 이름표로 찾는다. 새로 나타난 라디오는 내국인처럼 골라 둔 기본값이고 끌 수도 없어 그대로 둔다
        t.radio || (!!t.label && kept.some((k) => k.label === t.label));
  const wrong = (now: Toggle[]) => [
    ...now.filter(
      (t) =>
        t.checked &&
        !t.app &&
        !picked.has(t.identity) &&
        !initial(t) &&
        !(t.radio && accepted.includes(radioId(t, now) ?? "")),
    ),
    ...now.filter((t) => !t.checked && picked.has(t.identity)),
  ];
  const first = wrong(await toggles(page));
  if (!first.length) return undefined;
  // "전체 동의" 는 대개 맨 앞에 있고 끄면 고른 것까지 꺼진다. 뒤의 칸부터 꺼 그것이 저절로 꺼지게 한다
  // 라디오는 눌러도 꺼지지 않는다
  for (const { identity } of first
    .filter((t) => t.checked && !t.radio)
    .reverse()) {
    // 앞의 칸을 끄며 함께 꺼졌을 수 있다. 다시 누르면 켜지므로 지금 켜짐을 보고 누른다
    await page.verify();
    const el = page.target.screen.elements.find((e) => e.identity === identity);
    if (!el || el.disabled) break;
    try {
      await keep(page, el, false, true, true);
    } catch (error) {
      if (!(error instanceof ScreenFailure) || error.code !== "page_changed")
        throw error;
      break;
    }
  }
  const now = await toggles(page);
  const last = wrong(now);
  if (!last.length) return undefined;
  const names = [...first, ...last].map((t) => t.label || "이름표 없는 칸");
  const radios = last
    .filter((t) => t.radio && t.checked)
    .map((t) => ({
      id: radioId(t, now),
      label: `${t.question} → ${t.label}`,
    }))
    .filter((t) => t.id);
  return {
    agree_changed: [...new Set(names)].slice(0, 10),
    ...(radios.length ? { changed_radios: radios.slice(0, 10) } : {}),
  };
}

function checkLogin(page: LoginPage) {
  const { fields, mode, submitted, submit } = page.request;
  // 로그인 화면이 아니다. 화면의 비밀번호 칸은 보지 않는다
  if (fields.some((f) => f.kind === "account_number")) {
    check(!submit && fields.length === 1 && numberField(page.find(fields[0])));
    return;
  }
  const forms = page.docs.map((d) => d.form);
  const passwords = forms.reduce((sum, form) => sum + form.passwords, 0);
  check(passwords <= 1 && forms.every((f) => !f.newPassword));
  const credential = fields.some(
    (f) => f.kind === "username" || f.kind === "password",
  );
  if (mode === "basic") {
    const kinds = page.top.form.fields
      .map((f) => f.kind)
      .sort()
      .join(",");
    check(
      page.target === page.top &&
        ["username", "password", "password,username", "code"].includes(kinds) &&
        fields
          .map((f) => f.kind)
          .sort()
          .join(",") === kinds,
    );
  }
  const selected = fields.map((f) => {
    const el = page.find(f);
    check(
      el.tag === "input" &&
        !el.readOnly &&
        (mode !== "basic" || el.basic === f.kind),
    );
    switch (f.kind) {
      case "password":
        check(el.type === "password" && passwords === 1);
        break;
      case "username":
        check([...textTypes, "email"].includes(el.type));
        break;
      default:
        check(
          textTypes.includes(el.type) &&
            (credential ? f.kind === "captcha" : submitted && passwords === 0),
        );
    }
    return el;
  });
  check(selected.every((el) => el.formIdentity === selected[0].formIdentity));
  if (submit) {
    const button = page.find(submit);
    check(
      pressable(button) && button.formIdentity === selected[0].formIdentity,
    );
  }
}

const radioChoice = (el: ElementInfo) =>
  el.type === "radio" || el.role === "radio";
const genderChoice = (el: ElementInfo) =>
  el.tag === "input" || el.tag === "button"
    ? el.type === "button" || el.type === "radio"
    : el.tag !== "a" && ["button", "radio", "option"].includes(el.role);

function checkAuth(page: LoginPage) {
  const { fields, submit, app, consent } = page.request;
  check(pressable(page.find(submit!)) && app?.n !== submit!.n);
  if (app) check(pressable(page.find(app)));
  if (consent) check(toggle(page.find(consent)));
  for (const term of page.request.agree ?? []) check(toggle(page.find(term)));
  const { authFields, authControls } = page.target.screen;
  check(authFields);
  const scope = [...authFields, ...(authControls ?? [])];
  for (const n of authFields) {
    const el = page.target.screen.elements.find((e) => e.n === n);
    check(el);
    if (el.tag === "textarea" || authValueField(el))
      check(fields.some((f) => f.n === n));
  }
  for (const f of fields) {
    const el = page.find(f);
    check(scope.includes(el.n) && !el.readOnly);
    if (f.alternate) {
      const other = page.find(f.alternate);
      check(
        scope.includes(other.n) &&
          !other.readOnly &&
          genderChoice(el) &&
          genderChoice(other) &&
          el.label &&
          other.label &&
          el.label !== other.label &&
          radioChoice(el) === radioChoice(other) &&
          el.formIdentity === other.formIdentity &&
          (el.type !== "radio" ||
            (other.type === "radio" && el.name && el.name === other.name)),
      );
    } else if (el.tag === "select") {
      check(
        f.options && JSON.stringify(f.options) === JSON.stringify(el.options),
      );
    } else {
      check(
        f.kind !== "phone_prefix" &&
          !f.options &&
          el.tag === "input" &&
          (textTypes.includes(el.type) ||
            (el.type === "password" && f.kind === "rrn_back")),
      );
    }
  }
}

// 앱이나 선택지를 누른 뒤 사이트가 같은 노드의 이름표에 "선택됨" 을 붙이면 그 서명을 새로 읽는다.
function adoptChoice(page: LoginPage, app: Picked) {
  const same = page.target.screen.elements.find(
    (el) => el.identity === app.identity && !el.disabled,
  );
  if (same) {
    app.n = same.n;
    app.signature = same.signature;
  }
  return !!same;
}

/** 간편인증이 어디까지 갔는가. 멈추면 로그에 남기므로 값, 이름표, 주소를 넣지 않는다. */
type Progress = { step: string; target: string };

async function refresh(page: LoginPage, rebind = false) {
  const { app, fields, submit } = page.request;
  if (page.request.purpose !== "login") {
    if (rebind && !app) {
      // 결제 창은 누를 앱이 없어 읽은 화면의 번호로 바로 넣는다. 칸에 넣는 동안 번호가 밀려도 같은 노드만 쓴다
      await page.verify();
      for (const picked of [...fields, submit!, ...(page.request.agree ?? [])])
        page.rebind(picked);
    }
    await page.verify([
      ...(app ? [app.n] : []),
      ...fields.flatMap((f) => (f.alternate ? [f.n, f.alternate.n] : [f.n])),
      submit!.n,
    ]);
    if (app) {
      adoptChoice(page, app);
      // 동의를 켜면 화면이 바뀌어 다른 동의 칸의 번호가 밀리는 사이트가 있다. 같은 노드의 지금 번호로 바꾼다
      if (rebind)
        for (const term of page.request.agree ?? []) page.rebind(term);
    }
    checkAuth(page);
  } else {
    await page.verify();
    if (rebind) {
      for (const field of fields) page.rebind(field);
      if (submit) page.rebind(submit);
    }
    checkLogin(page);
  }
}

// 앱을 누른 뒤 새로 그려진 요소를 서명으로 다시 고른다. 첫 입력부터는 문서와 노드까지 고정한다.
async function prepareAuth(page: LoginPage, at: Progress) {
  const r = page.request;
  const { app } = r;
  await page.verify();
  const resolve = (p: Picked) => {
    const matches = page.target.screen.elements.filter(
      (el) => el.signature === p.signature,
    );
    check(matches.length === 1 && !matches[0].disabled);
    return matches[0];
  };
  const select = async (p: Picked) => {
    const el = page.find(p);
    check(pressable(el));
    // 고른 앱을 한 번 더 누르면 풀리는 사이트가 있어, 이미 골라져 있으면 누르지 않는다
    if ((await readToggles(page, el.identity)).chosen) return;
    await page.click(el);
  };
  const waitFor = async (find: () => unknown) => {
    const until = performance.now() + 3000;
    for (;;) {
      await page.verify();
      try {
        await find();
        return;
      } catch (error) {
        if (
          !(error instanceof ScreenFailure) ||
          error.code !== "page_changed" ||
          performance.now() >= until
        )
          throw error;
        await pause(50, undefined, { signal: page.signal });
      }
    }
  };
  // 앱을 누르면 선택 동의까지 켜는 사이트가 있어 누르기 전의 켜짐을 읽어 둔다
  const before = await toggles(page);
  at.step = "press";
  at.target = "app";
  // 비서가 앱을 먼저 골라 선택지가 없는 화면이면 칸과 단추만 찾는다
  if (app) await select(app);
  const signature = app?.signature ?? "";
  const targets: [string, Picked][] = [
    ...(app ? [["app", app] as [string, Picked]] : []),
    ...r.fields.flatMap((f): [string, Picked][] =>
      f.alternate
        ? [
            [f.kind, f],
            [f.kind, f.alternate],
          ]
        : [[f.kind, f]],
    ),
    ["submit", r.submit!],
    ...(r.consent ? [["consent", r.consent] as [string, Picked]] : []),
    ...(r.agree ?? []).map((term): [string, Picked] => ["agree", term]),
  ];
  await waitFor(async () => {
    at.step = "find";
    for (const [target, p] of targets) {
      at.target = target;
      if (app && p === app) {
        if (adoptChoice(page, app)) continue;
        // 노드가 새로 그려졌으면 누르기 전의 서명으로 찾는다
        app.signature = signature;
      }
      const el = resolve(p);
      p.identity = el.identity;
      p.n = el.n;
    }
    at.step = "check";
    at.target = "form";
    await refresh(page);
  });
  if (r.consent) {
    at.step = "press";
    at.target = "consent";
    await keep(page, r.consent, false, true);
  }
  return before;
}

const alertWait = 1200;
// 서버가 본인 정보를 먼저 가린 뒤에 짧게 자른다. 여기서 짧게 자르면 끊긴 번호 조각이 가려지지 않는다
const alertChars = 2000;

/** 단추를 누르고 잠깐 기다리며 사이트의 알림 창(alert)을 닫고 그 글을 돌려준다. 고르는 창(confirm)은 사람의 선택이라 답하지 않는다. */
async function pressForAlert(
  page: LoginPage,
  el: ElementInfo,
  pressing: () => Promise<void>,
) {
  let message: string | undefined;
  const opened = (dialog: { type: string; message: string }) => {
    if (dialog.type !== "alert") return;
    message = filledValues.shorten(String(dialog.message), alertChars);
    void page.session
      .send("Page.handleJavaScriptDialog", { accept: true })
      .catch(() => {});
  };
  await page.session.send("Page.enable");
  page.keeping.add(page.request.tabId);
  page.session.on("Page.javascriptDialogOpening", opened);
  try {
    await page.click(el, undefined, pressing);
    await pause(alertWait, undefined, { signal: page.signal });
  } finally {
    page.session.off("Page.javascriptDialogOpening", opened);
    page.keeping.delete(page.request.tabId);
  }
  return message;
}

export async function clearDocument(
  page: LoginPage,
  context: number,
  ids: string[],
) {
  if (ids.length)
    await invoke(page.session, context, loginScreenSource, {
      op: "clearPinned",
      ids,
    });
}

export async function fill(
  page: LoginPage,
  values: LoginBytes,
  filling: () => void = () => {},
  /** 제출을 누르기 바로 전에 부른다. 비서가 넣기만 하면 다 넣은 뒤에 부른다. 던지면 누르지 않고 넣은 값을 비운다. */
  submitting: () => void | Promise<void> = () => {},
) {
  const { purpose } = page.request;
  const at: Progress = { step: "press", target: "app" };
  try {
    return await fillSteps(page, values, at, filling, submitting);
  } catch (error) {
    if (purpose !== "login") {
      const kind =
        error instanceof ScreenFailure
          ? error.code
          : page.signal.aborted
            ? "aborted"
            : "error";
      console.error(
        `간편인증 멈춤 purpose=${purpose} step=${at.step} target=${at.target} kind=${kind}`,
      );
    }
    throw error;
  }
}

async function fillSteps(
  page: LoginPage,
  values: LoginBytes,
  at: Progress,
  filling: () => void,
  submitting: () => void | Promise<void>,
) {
  const r = page.request;
  const auth = r.purpose !== "login";
  let kept;
  await page.session.send("Page.bringToFront");
  let before: Toggle[] | undefined;
  if (r.purpose === "auth") before = await prepareAuth(page, at);
  else {
    at.step = "check";
    at.target = "form";
    await refresh(page);
    if (r.keep) {
      try {
        // 비서가 고른 유지 선택은 이름으로 다시 거르지 않는다
        kept = await keep(page, r.keep, false, r.assistant);
      } catch (error) {
        if (!(error instanceof ScreenFailure) || error.code !== "page_changed")
          throw error;
      }
    }
  }
  // 값을 넣기 전에 켠다. 켜지 못했으면 본인 정보를 넣지 않는다. 이미 켜진 칸은 누르지 않는다
  const agree = r.agree ?? [];
  if (!before && agree.length) before = await toggles(page);
  const picked = r.consent ? [...agree, r.consent] : agree;
  const unpicked = async () => {
    // 간편인증은 비서가 켤 동의가 없다고 해도 본다. 사이트가 스스로 켰을 수 있다
    if (!before) return undefined;
    at.step = "check";
    at.target = "agree";
    const changed = await undoUnpicked(page, picked, before);
    if (!changed) return undefined;
    // 이름표는 응답에만 담고 로그에는 넣지 않는다
    console.error(
      `간편인증 멈춤 purpose=${r.purpose} step=check target=agree kind=agree_changed`,
    );
    return { submitted: false, ...changed };
  };
  for (const term of agree) {
    at.step = "press";
    at.target = "agree";
    await refresh(page, true);
    check((await keep(page, term, false, true)).after);
  }
  const early = await unpicked();
  if (early) {
    values.wipe();
    return early;
  }
  at.step = "check";
  at.target = "form";
  await refresh(page, true);
  const { context, document } = page.target;
  const written: string[] = [];
  filling();
  // 로그인 창에는 남은 창을 찾아 닫을 표시를 둔다. 본인 정보를 넣은 창은 비서가 이어 쓰므로
  // 비서가 넣은 값을 다시 읽거나 찍지 못하게 하는 표시를 남긴다. 값을 넣다 실패해도 지우지 않는다
  // 비서가 작업 탭에 넣는 저장한 값은 표시 대신 글에서 가린다(filled-values.ts)
  const gender = r.fields.find((field) => field.kind === "gender");
  const genderLabels = gender?.alternate
    ? [page.find(gender).label, page.find(gender.alternate).label]
    : gender?.options;
  if (!r.assistant)
    for (const at of new Set([page.top.context, context]))
      await invoke(page.session, at, loginScreenSource, {
        op: auth ? "markIdentity" : "mark",
        simpleAuth: r.purpose === "auth",
        gender: at === context ? genderLabels : undefined,
      });
  let submitted = false;
  // 인증 요청은 두 번 가면 안 된다. 누르기 시작한 뒤에는 실패해도 누르지 않은 것으로 답하지 않는다
  let pressed = false;
  // 요청 단추를 누른 뒤 사이트가 띄운 알림 창의 글이다. 요청을 받지 않은 까닭일 수 있어 돌려준다
  let alert: string | undefined;
  try {
    for (const field of r.fields) {
      at.step = "fill";
      at.target = field.kind;
      await refresh(page, true);
      let el = page.find(field);
      if (field.alternate) {
        const other = page.find(field.alternate);
        await page.point(el);
        await page.point(other);
        const selected = values.take(field.kind) === "MALE" ? el : other;
        // 앱처럼 다시 누르면 풀리는 사이트가 있어, 이미 골라져 있으면 누르지 않는다
        if (!(await readToggles(page, selected.identity)).chosen) {
          written.push(selected.identity);
          await page.click(selected);
        }
        // 두 단추에 다시 손대지 않는다. 사이트가 새 노드로 그려도 문서에 남긴 두 이름으로 가린다.
        r.fields = r.fields.filter((entry) => entry !== field);
        continue;
      }
      await page.point(el);
      written.push(el.identity);
      if (el.tag === "select") {
        const option = values.take(field.kind);
        check(el.options?.includes(option));
        await page.command(el, "choose", { option });
      } else {
        check(
          (
            await page.command(el, "focus", {
              unmarked: auth || r.assistant,
            })
          ).focused,
        );
        await refresh(page, true);
        el = page.find(field);
        await page.point(el, true);
        const target = el;
        await typeText(
          (method, params) => page.session.send(method, params),
          values.take(field.kind),
          async () => {
            await page.command(target, "focused");
            page.signal.throwIfAborted();
          },
        );
      }
    }
    // 값을 넣는 사이 사이트가 뒤늦게 켠 동의가 있을 수 있어 누르기 직전에 한 번 더 본다. 멈추면 넣은 칸은 아래에서 비운다
    const late = await unpicked();
    if (late) return late;
    // 비서가 받아들인 라디오 가운데 정말 켜진 채 보내는 것이다. 받는 쪽이 대화에 남긴다
    const accepted = r.radios ?? [];
    const now = accepted.length ? await toggles(page) : [];
    const on = now
      .filter((t) => t.radio && t.checked)
      .map((t) => radioId(t, now) ?? "")
      .filter((id) => accepted.includes(id));
    at.step = "press";
    at.target = "submit";
    await refresh(page, true);
    if (kept && r.keep) {
      try {
        page.rebind(r.keep);
        kept.after = (await page.command(page.find(r.keep), "keep")).checked;
      } catch (error) {
        if (!(error instanceof ScreenFailure)) throw error;
        kept.after = false;
      }
    }
    // 뒤에 원격 화면에서 낸 비밀번호가 같은 칸의 것인지 받는 쪽이 비교하게, 넣은 비밀번호 칸의 해시를 제출하기 전에 읽는다
    const passwordField =
      r.purpose === "login" && r.fields.some((f) => f.kind === "password")
        ? passwordFieldHash(
            await invoke(page.session, context, loginForm, {
              op: "passwordField",
            }),
          )
        : undefined;
    const pressing = async () => {
      await submitting();
      page.signal.throwIfAborted();
      pressed = auth || r.assistant === true;
    };
    if (r.submit && r.purpose === "auth")
      alert = await pressForAlert(page, page.find(r.submit), pressing);
    else if (r.submit)
      await page.click(page.find(r.submit), undefined, pressing);
    else if (r.assistant) await submitting();
    else {
      check(!auth);
      const last = page.find(r.fields.at(-1)!);
      await page.point(last, true);
      await page.command(last, "focused");
      page.signal.throwIfAborted();
      for (const type of ["keyDown", "keyUp"] as const)
        await page.session.send("Input.dispatchKeyEvent", {
          type,
          key: "Enter",
          code: "Enter",
          windowsVirtualKeyCode: 13,
          ...(type === "keyDown" ? { text: "\r" } : {}),
        });
    }
    submitted = true;
    return {
      submitted,
      host: new URL(document.url).hostname,
      timeOrigin: document.timeOrigin,
      ...(auth ? { url: document.url } : {}),
      ...(alert ? { alert } : {}),
      ...(on.length ? { kept_radios: on } : {}),
      kept,
      ...(passwordField ? { passwordField } : {}),
    };
  } catch (error) {
    // 누르는 순간 창이 닫히면 응답을 잃는다. 누르기 전의 거절인 page_changed 와 나누어 결과를 모른다고 답한다
    if (pressed && r.assistant) return { submitted: false, unknown: true };
    if (pressed) throw new ScreenFailure("timeout");
    throw error;
  } finally {
    values.wipe();
    // 실패하면 같은 격리 공간의 같은 노드만 비운다. 이동한 뒤 같은 번호를 받은 다른 칸은 건드리지 않는다.
    // 제출 뒤에는 사이트의 비동기 제출 처리가 값을 읽을 수 있게 결과 판정이 끝날 때까지 둔다.
    if (!submitted && !pressed)
      await clearDocument(page, context, written).catch(() => {});
  }
}
