import { requireLogin } from "./login-codec.ts";
import { allowSite, ScreenFailure } from "../server/sites.ts";
import { type Operation, sha256Hex } from "../server/protocol.ts";

export const MAX_AUTH_APPS = 20;
export type DocumentId = {
  id: string;
  parent: string | null;
  url: string;
  timeOrigin: number;
  loader: string;
};
export type Picked = { n: number; signature: string; identity: string };
export type Field = Picked & {
  kind: string;
  options?: string[];
  alternate?: Picked;
};
export type LoginRequest = {
  tabId: string;
  // payment 는 승인한 구매가 연 작업 탭의 결제 창에 본인 정보를 넣는 login.auth 에만 쓴다.
  purpose: "work" | "login" | "auth" | "payment";
  site: string;
  host: string;
  documents: DocumentId[];
  frameId: string;
  fields: Field[];
  values: Record<string, string>;
  mode: "basic" | "judged";
  submitted: boolean;
  submit: Picked | null;
  // 비서가 작업 탭의 칸과 단추를 골랐다(value-fill.ts). 제출 단추가 없으면 넣기만 하고, 로그인 창 표시를 남기지 않는다.
  assistant?: boolean;
  /** 끼워진 화면은 최상위와 출처가 같은 것만 본다. */
  sameHost?: boolean;
  keep?: Picked;
  app?: Picked;
  consent?: Picked;
  approved?: boolean;
  // 결제 창이나 간편인증 요청에 필요한 필수 약관의 체크 칸이다. 무엇이 필수인지는 비서가 고른다.
  agree?: Picked[];
  // 사이트가 스스로 골라도 켜진 채 보낼 라디오의 번호다(login-fill.ts 의 radioId). 비서가 앞 답의 changed_radios 에서 고른다.
  radios?: string[];
  target: Picked;
  dialog?: boolean;
  refs?: string[];
  authRefs?: string[];
  appRefs?: string[];
  url: string;
  originalUrl: string;
  opening: string;
  domains: string[];
};
const loginKinds = ["username", "password", "code", "answer", "captcha"];
const authKinds = [
  "name",
  "birth",
  "gender_digit",
  "gender",
  "rrn_back",
  "phone",
  "carrier",
];
const paymentKinds = ["phone", "birth"];
export const registeredDomain = (s: unknown) =>
  typeof s === "string" &&
  s.length <= 253 &&
  /^[a-z0-9-]+(?:\.[a-z0-9-]+)+$/.test(s);
export const tabId = (s: unknown) =>
  typeof s === "string" && /^[a-z0-9]{1,128}$/i.test(s);
const picked = (p: Picked) =>
  Number.isSafeInteger(p?.n) &&
  p.n >= 0 &&
  typeof p.signature === "string" &&
  /^[a-f0-9]{64}$/.test(p.signature) &&
  typeof p.identity === "string" &&
  /^[a-f0-9-]{36}$/.test(p.identity);
const sameSite = (host: string, site: string) =>
  host === site || host.endsWith("." + site);
export function allowed(
  url: string,
  r: LoginRequest,
  topUrl = url,
  httpRead = false,
) {
  const host = allowSite(url, { ownedSites: [] });
  const parsed = new URL(url);
  if (
    (parsed.protocol !== "https:" &&
      !(httpRead && parsed.protocol === "http:")) ||
    parsed.username ||
    parsed.password ||
    !sameSite(host, r.site) ||
    (r.sameHost && parsed.origin !== new URL(topUrl).origin) ||
    ((["auth", "payment"].includes(r.purpose) || r.authRefs !== undefined) &&
      (host !== r.host || parsed.origin !== new URL(topUrl).origin))
  )
    throw new ScreenFailure("blocked_site");
  return host;
}
export function validateLogin(op: Operation, caller: string, r: LoginRequest) {
  requireLogin(r && typeof r === "object" && !Array.isArray(r));
  if (op === "cookies.clear") {
    requireLogin(
      caller === "system" &&
        Array.isArray(r.domains) &&
        r.domains.length > 0 &&
        r.domains.length <= 32 &&
        r.domains.every(registeredDomain),
    );
    for (const host of r.domains)
      allowSite("https://" + host, { ownedSites: [] });
    return;
  }
  requireLogin(
    caller === "login" ||
      (op === "login.read" &&
        r.purpose === "work" &&
        ["system", "tool"].includes(caller)),
  );
  if (op !== "login.fill" && op !== "login.auth")
    requireLogin(!Object.hasOwn(r, "values"));
  if (op === "login.marked") return;
  if (op === "login.tabs" && r.opening !== undefined) {
    requireLogin(
      typeof r.opening === "string" && /^[a-z0-9_-]{16,64}$/i.test(r.opening),
    );
    return;
  }
  const payment = op === "login.auth" && r.purpose === "payment";
  requireLogin(
    tabId(r.tabId) &&
      (payment || ["work", "login", "auth"].includes(r.purpose)),
  );
  if (op === "login.release") {
    requireLogin(r.purpose === "login");
    return;
  }
  if (op === "login.tabs" || op === "login.close") {
    requireLogin(r.purpose !== "work");
    return;
  }
  if (op === "login.read") {
    for (const refs of [r.refs, r.authRefs, r.appRefs])
      if (refs !== undefined)
        requireLogin(
          Array.isArray(refs) &&
            refs.length <= MAX_AUTH_APPS + 12 &&
            new Set(refs).size === refs.length &&
            refs.every(
              (s) =>
                typeof s === "string" &&
                /^(?:f[1-9]\d{0,5})?e[1-9]\d{0,3}$/.test(s),
            ),
        );
    if (r.appRefs)
      requireLogin(
        r.appRefs.length <= MAX_AUTH_APPS &&
          r.appRefs.every((ref) => r.authRefs?.includes(ref)),
      );
    if (r.authRefs)
      requireLogin(r.authRefs.every((ref) => r.refs?.includes(ref)));
    if (r.site === undefined) {
      requireLogin(r.purpose !== "auth");
      return;
    }
  }
  requireLogin(
    registeredDomain(r.site) &&
      registeredDomain(r.host) &&
      sameSite(r.host, r.site),
  );
  allowed("https://" + r.host, r);
  if (op === "login.read") return;
  // 판단이 본 작업 탭도 읽는다. 전용 창인지와 용도가 다르면 읽기 전에 거절한다.
  if (op === "login.site-display") return;
  if (["login.open", "login.reopen", "login.resume"].includes(op)) {
    requireLogin(typeof r.url === "string" && allowed(r.url, r) === r.host);
    if (op === "login.open")
      requireLogin(
        typeof r.opening === "string" && /^[a-z0-9_-]{16,64}$/i.test(r.opening),
      );
    if (op === "login.resume") {
      requireLogin(typeof r.originalUrl === "string");
      allowed(r.originalUrl, r);
    }
    return;
  }
  requireLogin(
    r.purpose !== "work" &&
      tabId(r.frameId) &&
      Array.isArray(r.documents) &&
      r.documents.length > 0 &&
      r.documents.length <= 32,
  );
  const ids = new Set<string>();
  for (const doc of r.documents) {
    requireLogin(
      tabId(doc?.id) &&
        !ids.has(doc.id) &&
        (ids.size ? ids.has(doc.parent!) : doc.parent === null) &&
        tabId(doc.loader) &&
        typeof doc.url === "string" &&
        Number.isFinite(doc.timeOrigin) &&
        doc.timeOrigin > 0,
    );
    const host = allowed(doc.url, r, r.documents[0].url);
    requireLogin(ids.size || host === r.host);
    ids.add(doc.id);
  }
  requireLogin(ids.has(r.frameId));
  if (op === "login.clear") return;
  if (["login.press", "login.keep", "login.picture"].includes(op)) {
    requireLogin(
      picked(r.target) &&
        (r.dialog === undefined || typeof r.dialog === "boolean"),
    );
    return;
  }
  const auth = op === "login.auth";
  requireLogin(
    auth
      ? (payment
          ? !r.app && !r.consent
          : r.purpose === "auth" && (!r.app || picked(r.app))) &&
          picked(r.submit!) &&
          (!r.consent || (picked(r.consent) && r.approved === true))
      : op === "login.fill" &&
          r.purpose === "login" &&
          ["basic", "judged"].includes(r.mode) &&
          typeof r.submitted === "boolean" &&
          (r.submit === null || picked(r.submit)) &&
          (!r.keep || picked(r.keep)),
  );
  requireLogin(
    Array.isArray(r.fields) &&
      r.fields.length <= (auth && !payment ? authKinds.length + 1 : 5) &&
      ((auth && !payment) || r.fields.length > 0) &&
      r.values &&
      typeof r.values === "object" &&
      !Array.isArray(r.values),
  );
  const kinds = new Set<string>();
  const targets = new Set<number>();
  for (const field of r.fields) {
    requireLogin(picked(field) && !targets.has(field.n));
    targets.add(field.n);
    const prefix = auth && !payment && field.kind === "phone_prefix";
    const allowedKinds = payment ? paymentKinds : auth ? authKinds : loginKinds;
    requireLogin(
      (prefix || allowedKinds.includes(field.kind)) && !kinds.has(field.kind),
    );
    kinds.add(field.kind);
    if (field.kind === "gender") {
      if (field.options !== undefined) {
        requireLogin(
          field.options?.length === 2 && field.alternate === undefined,
        );
      } else {
        requireLogin(
          picked(field.alternate!) &&
            !targets.has(field.alternate!.n) &&
            field.signature !== field.alternate!.signature &&
            ["MALE", "FEMALE"].includes(r.values.gender),
        );
        targets.add(field.alternate!.n);
      }
    } else requireLogin(field.alternate === undefined);
    if (field.options !== undefined)
      requireLogin(
        auth &&
          !payment &&
          Array.isArray(field.options) &&
          field.options.length > 0 &&
          field.options.length <= 30 &&
          field.options.every(
            (s) => typeof s === "string" && s.length > 0 && s.length <= 40,
          ) &&
          new Set(field.options).size === field.options.length,
      );
  }
  if (kinds.delete("phone_prefix"))
    requireLogin(
      kinds.has("phone") &&
        r.fields.some((f) => f.kind === "phone_prefix" && f.options) &&
        !r.fields.find((f) => f.kind === "phone")?.options &&
        typeof r.values.phone === "string" &&
        /^\d{11}$/.test(r.values.phone),
    );
  if (r.agree !== undefined) {
    requireLogin(
      auth &&
        Array.isArray(r.agree) &&
        r.agree.length > 0 &&
        r.agree.length <= 10,
    );
    for (const term of r.agree) {
      requireLogin(
        picked(term) && !targets.has(term.n) && term.n !== r.submit!.n,
      );
      targets.add(term.n);
    }
  }
  if (r.radios !== undefined)
    requireLogin(
      auth &&
        !payment &&
        Array.isArray(r.radios) &&
        r.radios.length > 0 &&
        r.radios.length <= 10 &&
        r.radios.every(
          (id) => typeof id === "string" && /^r[a-f0-9]{12}$/.test(id),
        ),
    );
  requireLogin(Object.keys(r.values).length === kinds.size);
  for (const kind of kinds) {
    const v = r.values[kind];
    requireLogin(
      Object.hasOwn(r.values, kind) &&
        typeof v === "string" &&
        v.length > 0 &&
        v.isWellFormed() &&
        Buffer.byteLength(v) <= (auth ? 120 : 512),
    );
  }
  if (auth) {
    requireLogin(!r.keep && !r.dialog && r.app?.n !== r.submit!.n);
    const gender = r.fields.find((field) => field.kind === "gender");
    if (gender)
      for (const choice of [gender, gender.alternate])
        requireLogin(
          !choice ||
            (choice.n !== r.app?.n &&
              choice.n !== r.submit!.n &&
              choice.n !== r.consent?.n),
        );
    for (const field of r.fields) {
      if (!field.options) continue;
      const choice =
        field.kind === "phone_prefix"
          ? r.values.phone.slice(0, 3)
          : r.values[field.kind];
      requireLogin(field.options.includes(choice));
    }
  } else requireLogin(!r.app && !r.consent && !r.dialog);
  if (
    !auth &&
    (kinds.has("code") ||
      kinds.has("answer") ||
      (kinds.has("captcha") && kinds.size === 1))
  )
    requireLogin(r.submitted && kinds.size === 1);
}

export class LoginBytes {
  private data = new Map<string, Buffer>();
  constructor(r: {
    values: Record<string, string>;
    fields: { kind: string }[];
  }) {
    const split = r.fields.some((f) => f.kind === "phone_prefix");
    for (const [kind, value] of Object.entries(r.values)) {
      const bytes = Buffer.from(value);
      delete r.values[kind];
      if (kind === "phone" && split) {
        this.data.set("phone_prefix", bytes.subarray(0, 3));
        this.data.set(kind, bytes.subarray(3));
      } else this.data.set(kind, bytes);
    }
  }
  /** 그 값과 글자까지 같은 글인지 보는 함수다. 지운 뒤에도 쓰도록 값 대신 해시를 갖는다. */
  same(kind: string) {
    const hash = sha256Hex(this.data.get(kind)!);
    return (text: string) => sha256Hex(text) === hash;
  }
  length(kind: string) {
    return this.data.get(kind)!.length;
  }
  take(kind: string) {
    const value = this.data.get(kind)!;
    try {
      return value.toString();
    } finally {
      value.fill(0);
    }
  }
  wipe() {
    for (const bytes of this.data.values()) bytes.fill(0);
  }
}
