// 로그인 방법이 여럿인 지어낸 사이트다. 이름, 값, 코드는 모두 가짜이고 실제 서비스와 관계없다.
// 간편 로그인 단추의 글만 실제 서비스 이름이다. 판단이 이름으로 그 서비스의 주소를 알아야 단추를 고르기 때문이고, 누르면 이 사이트 안에 머문다.
// 화면의 종류(kind)마다 로그인 카드가 방법을 고르게 하는지, 코드와 QR 을 옮겨 보이는지, 앱에서 승인한 뒤 스스로 끝나는지 확인한다.

export const KINDS = [
  "three",
  "single",
  "tabs",
  "providers",
  "window",
  "confirm",
  "notice",
  "onecode",
  "pin",
  "pay",
] as const;
export type Kind = (typeof KINDS)[number];

/** 지어낸 계정이다. */
export const ACCOUNT = { id: "tester01", password: "sample-pass-01" };
export const RECEIPT = "CL-48213";

export interface State {
  kind: Kind;
  /** 코드가 살아 있는 초다. */
  life: number;
  code: string;
  issuedAt: number;
  issued: number;
  /** 휴대폰 앱에서 승인했다. 로그인 화면이 다음에 물을 때 넘어간다. */
  approved: boolean;
  sessions: Set<string>;
  log: string[];
}

export interface Request {
  method: string;
  path: string;
  body: string;
  session?: string;
}

export interface Reply {
  status: number;
  type?: string;
  body?: string;
  location?: string;
  session?: string;
}

export const fresh = (now: number): State => ({
  kind: "three",
  life: 180,
  code: codeOf(1),
  issuedAt: now,
  issued: 1,
  approved: false,
  sessions: new Set(),
  log: [],
});

/** n 번째 코드다. 확인하는 쪽이 앞 코드와 새 코드를 구분할 수 있게 차례로 정해진다. */
export function codeOf(n: number): string {
  const digits = String((n * 48271 * 7919) % 100_000_000).padStart(8, "0");
  return `${digits.slice(0, 4)} ${digits.slice(4)}`;
}

function renew(state: State, now: number) {
  state.issued += 1;
  state.code = codeOf(state.issued);
  state.issuedAt = now;
}

/** 확인하는 쪽이 화면의 종류와 코드의 수명, 앱 승인을 바꾼다. */
export function control(state: State, query: URLSearchParams, now: number) {
  if (query.has("reset")) Object.assign(state, fresh(now));
  const kind = KINDS.find((each) => each === query.get("kind"));
  if (kind) state.kind = kind;
  if (query.has("life")) state.life = Number(query.get("life"));
  if (query.has("approve")) state.approved = true;
  return { ...state, sessions: state.sessions.size };
}

/** 코드가 바뀔 때마다 모양이 달라지는 QR 꼴의 그림이다. 찍어도 아무것도 나오지 않는다. */
export function qr(seed: string): string {
  const size = 25;
  const finder = (x: number, y: number) =>
    [
      [0, 0],
      [size - 7, 0],
      [0, size - 7],
    ].some(([a, b]) => x >= a - 1 && x < a + 8 && y >= b - 1 && y < b + 8);
  let value = [...seed].reduce(
    (sum, c) => (sum * 31 + c.charCodeAt(0)) >>> 0,
    7,
  );
  let dots = "";
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      value = (Math.imul(value, 1103515245) + 12345) >>> 0;
      if (!finder(x, y) && (value >>> 16) % 2) dots += `M${x} ${y}h1v1h-1z`;
    }
  }
  const eye = (x: number, y: number) =>
    `<path fill-rule="evenodd" d="M${x} ${y}h7v7h-7zM${x + 1} ${y + 1}v5h5v-5zM${x + 2} ${y + 2}h3v3h-3z"/>`;
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="-2 -2 29 29" width="180" height="180"><path fill="#fff" d="M-2-2h29v29h-29z"/><path d="${dots}"/>${eye(0, 0)}${eye(18, 0)}${eye(0, 18)}</svg>`;
}

const page = (title: string, body: string): Reply => ({
  status: 200,
  type: "text/html; charset=utf-8",
  body: `<!doctype html><html lang="ko"><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>${title}</title><body style="font-family:sans-serif;margin:20px">${body}</body></html>`,
});

const idForm = (why?: string) =>
  `<section><h2>아이디 로그인</h2>${why ? `<p role="alert">${why}</p>` : ""}<form method="post" action="/login"><p><label>아이디 <input name="id" autocomplete="username"></label></p><p><label>비밀번호 <input name="pw" type="password" autocomplete="current-password"></label></p><button type="submit">로그인</button></form></section>`;

const codeBox = (state: State, left: number) =>
  `<section><h2>일회용 번호 로그인</h2>${
    left > 0
      ? `<p>구름나루 앱의 설정, 로그인 관리, 일회용 번호 로그인에 아래 번호를 넣어 주세요.</p><p id="code" style="font-size:28px">${state.code}</p><p>남은 시간 <span id="left" data-left="${left}">${clock(left)}</span></p>`
      : "<p>번호의 유효 시간이 지났습니다. 새 번호를 받아 주세요.</p>"
  }<form method="post" action="/renew"><button type="submit">새 번호 받기</button></form></section>`;

const qrBox = (state: State) =>
  `<section><h2>QR 코드 로그인</h2><p>구름나루 앱의 QR 찍기로 아래 그림을 찍어 주세요.</p><img alt="로그인 QR 코드" width="180" height="180" src="/qr.svg?n=${state.issued}"></section>`;

/** 창의 읽기 전용 칸에 띄우는 7자리 코드다. */
export const lockedCode = (code: string) => code.replace(/\D/g, "").slice(0, 7);

/** QR 과 읽기 전용 코드 칸이 함께 있는 창이다. 칸에는 이름표가 없고 가까운 글만 무엇인지 말한다. */
const windowBox = (state: State, left: number, said = "") =>
  `<div role="dialog" aria-modal="true" style="border:1px solid;padding:16px"><h2>앱카드 로그인</h2><ol><li>구름나루 앱에서 PC 로그인 선택</li><li>7자리 인증코드 입력 또는 QR코드 촬영<div><img alt="QR 코드" width="180" height="180" src="/qr.svg?n=${state.issued}"><p>남은 시간 <span id="left" data-left="${left}">${clock(left)}</span></p><div><span>7자리 인증코드</span><div><input type="tel" readonly value="${lockedCode(state.code)}"></div></div></div></li><li>결제비밀번호 6자리 입력</li></ol>${said}<button type="button">취소</button>${state.kind === "window" ? '<button type="button">확인</button>' : '<form method="post" action="/confirm" style="display:inline"><button type="submit">확인</button></form>'}</div>`;

/** 창 안에 로그인 비밀번호가 아닌 결제비밀번호 칸까지 있는 창이다. */
const pinBox = (state: State, left: number) =>
  windowBox(state, left).replace(
    "<li>결제비밀번호 6자리 입력</li>",
    '<li><label>결제비밀번호 6자리 입력 <input type="password" name="pin" maxlength="6" inputmode="numeric"></label></li>',
  );

/** 로그인 창과 모양이 같은 결제 승인 창이다. 카드가 코드와 QR 을 보이거나 확인을 누르면 안 된다. */
const payBox = (state: State, left: number) =>
  `<div role="dialog" aria-modal="true" style="border:1px solid;padding:16px"><h2>구름카드 결제</h2><p>햇살문구</p><p>결제 금액 12,000원</p><p>앱에서 결제 승인</p><img alt="QR 코드" width="180" height="180" src="/qr.svg?n=${state.issued}"><p>남은 시간 <span id="left" data-left="${left}">${clock(left)}</span></p><div><span>7자리 인증코드</span><input type="tel" readonly value="${lockedCode(state.code)}"></div><p id="said"></p><button type="button">결제 취소</button><form method="post" action="/confirm" style="display:inline"><button type="submit">결제 완료 확인</button></form></div>`;

const clock = (left: number) =>
  `${Math.floor(left / 60)}분 ${String(left % 60).padStart(2, "0")}초`;

/** 앱의 승인을 1초마다 묻고, 승인했으면 다음 화면으로 넘어간다. 남은 시간이 끝나면 화면을 다시 연다. */
const watch = `<script>setInterval(async()=>{const e=document.getElementById("left");if(e){const n=Math.max(0,e.dataset.left-1);e.dataset.left=n;e.textContent=Math.floor(n/60)+"분 "+String(n%60).padStart(2,"0")+"초";if(!n)return location.reload()}const r=await fetch("/approved");if((await r.text())==="yes")location.href="/enter"},1000)</script>`;

/** 앱에서 승인하면 스스로 넘어가지 않고 창 안의 글만 바꾼다. 사람이 확인을 눌러야 한다. */
const notice = `<script>setInterval(async()=>{const r=await fetch("/approved");if((await r.text())==="yes")document.getElementById("said").textContent="앱 인증이 완료되었습니다. 확인을 눌러 주세요."},1000)</script>`;

function login(state: State, now: number, tab: string, why?: string): Reply {
  const left = Math.max(
    0,
    state.life - Math.floor((now - state.issuedAt) / 1000),
  );
  const title = "로그인 - 구름나루";
  if (state.kind === "single")
    return page(title, `<h1>구름나루</h1>${idForm(why)}`);
  if (state.kind === "providers") {
    return page(
      title,
      `<h1>구름나루</h1><p>간편하게 시작하세요</p>${["카카오", "네이버"].map((name, i) => `<p><button type="button" onclick="location.href='/provider/${i + 1}'">${name}으로 로그인</button></p>`).join("")}`,
    );
  }
  if (state.kind === "three") {
    return page(
      title,
      `<h1>구름나루</h1>${idForm(why)}${codeBox(state, left)}${qrBox(state)}${watch}`,
    );
  }
  if (state.kind === "onecode") {
    return page(title, `<h1>구름나루</h1>${codeBox(state, left)}${watch}`);
  }
  if (state.kind === "pin") {
    return page(title, `<h1>구름나루</h1>${pinBox(state, left)}${watch}`);
  }
  if (state.kind === "pay") {
    return page(
      "결제 승인 - 구름나루",
      `<h1>구름나루</h1>${payBox(state, left)}${notice}`,
    );
  }
  if (state.kind === "window") {
    return page(title, `<h1>구름나루</h1>${windowBox(state, left)}${watch}`);
  }
  if (state.kind === "confirm" || state.kind === "notice") {
    const said = `<p id="said">${why ?? ""}</p>`;
    return page(
      title,
      `<h1>구름나루</h1>${windowBox(state, left, said)}${state.kind === "notice" ? notice : ""}`,
    );
  }
  const tabs = [
    ["id", "아이디"],
    ["code", "일회용 번호"],
    ["qr", "QR 코드"],
  ]
    .map(
      ([key, name]) =>
        `<a role="tab" aria-selected="${key === tab}" href="/login?tab=${key}" style="padding:10px">${name}</a>`,
    )
    .join("");
  const shown =
    tab === "code"
      ? codeBox(state, left)
      : tab === "qr"
        ? qrBox(state)
        : idForm(why);
  return page(
    title,
    `<h1>구름나루</h1><div role="tablist">${tabs}</div>${shown}${watch}`,
  );
}

/** 요청 하나의 답이다. 상태는 부르는 쪽이 갖는다. */
export function respond(state: State, request: Request, now: number): Reply {
  const url = new URL(request.path, "https://fake.invalid");
  const inside =
    request.session !== undefined && state.sessions.has(request.session);
  const go = (location: string, session?: string): Reply => ({
    status: 302,
    location,
    session,
  });
  if (url.pathname !== "/approved")
    state.log.push(`${request.method} ${url.pathname}${url.search}`);
  switch (url.pathname) {
    case "/":
      return go(inside ? "/my" : "/login");
    case "/approved":
      return {
        status: 200,
        type: "text/plain",
        body: state.approved ? "yes" : "no",
      };
    case "/qr.svg":
      return { status: 200, type: "image/svg+xml", body: qr(state.code) };
    case "/renew":
      if (request.method === "POST") renew(state, now);
      return go("/login?tab=code");
    case "/confirm":
      if (request.method === "POST" && state.approved) return go("/enter");
      return login(
        state,
        now,
        "id",
        "아직 앱 인증이 확인되지 않았습니다. 앱에서 인증한 뒤 확인을 눌러 주세요.",
      );
    case "/enter": {
      // 로그인 창이던 탭이 결제 승인 창으로 바뀐다. 카드가 이미 코드를 보인 뒤라 확인을 누르기 가장 쉬운 때다
      if (!state.approved || state.kind === "pay") return go("/login");
      const session = crypto.randomUUID();
      state.sessions.add(session);
      return go("/my", session);
    }
    case "/login": {
      if (inside) return go("/my");
      if (request.method !== "POST")
        return login(state, now, url.searchParams.get("tab") ?? "id");
      const form = new URLSearchParams(request.body);
      if (
        form.get("id") !== ACCOUNT.id ||
        form.get("pw") !== ACCOUNT.password
      ) {
        return login(
          state,
          now,
          "id",
          "아이디 또는 비밀번호가 올바르지 않습니다.",
        );
      }
      const session = crypto.randomUUID();
      state.sessions.add(session);
      return go("/my", session);
    }
    case "/my":
      return inside
        ? page(
            "이용 내역 - 구름나루",
            `<header><h1>구름나루</h1><p>시험 님 환영합니다</p><a href="#">로그아웃</a></header><main><h2>이용 내역</h2><p>승인 번호 ${RECEIPT}, 햇살문구, 12,000원</p></main>`,
          )
        : go("/login");
    default:
      return url.pathname.startsWith("/provider/")
        ? page("계정 로그인", idForm())
        : { status: 404, type: "text/plain", body: "없는 화면" };
  }
}
