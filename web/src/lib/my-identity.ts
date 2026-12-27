import type { ContractData } from "@/lib/control-plane-contract";
import type { components } from "@/lib/contracts/generated/control-plane";

/**
 * 「내 프로필」 의 본인 정보 카드다. 계약은 `contracts/control-plane/platform/identity.yaml` 의 `/api/v1/me/identity` 가 갖는다. 생년월일, 성별,
 * 성별 숫자, 통신사의 값은 응답에 없고 저장됐다는 것만 온다.
 */
export type MyIdentity = ContractData<"/api/v1/me/identity", "get">;
export type IdentityKind = MyIdentity["saved"][number];
type Carrier = components["schemas"]["IdentityCarrier"];
type Gender = components["schemas"]["IdentityGender"];

/** 고치는 본문의 바이트 상한이다. Control Plane 의 상한과 같다. */
export const IDENTITY_BODY_LIMIT = 8 * 1024;

export const GENDERS: readonly { value: Gender; label: string }[] = [
  { value: "MALE", label: "남" },
  { value: "FEMALE", label: "여" },
];

export const CARRIERS: readonly { value: Carrier; label: string }[] = [
  { value: "SKT", label: "SKT" },
  { value: "KT", label: "KT" },
  { value: "LGU", label: "LG U+" },
  { value: "SKT_MVNO", label: "SKT 알뜰폰" },
  { value: "KT_MVNO", label: "KT 알뜰폰" },
  { value: "LGU_MVNO", label: "LG U+ 알뜰폰" },
];

/** 고치는 양식의 칸이다. 이름은 서버가 받는 본문의 칸 이름과 같다. */
export const IDENTITY_FIELDS = [
  { name: "name", kind: "NAME", label: "이름" },
  {
    name: "birth",
    kind: "BIRTH",
    label: "생년월일",
    placeholder: "예: 19900131",
    numeric: true,
  },
  { name: "gender", kind: "GENDER", label: "성별", options: GENDERS },
  {
    name: "gender_digit",
    kind: "GENDER_DIGIT",
    label: "주민등록번호 뒷자리의 첫 숫자",
    numeric: true,
  },
  {
    name: "phone",
    kind: "PHONE",
    label: "휴대폰 번호",
    placeholder: "예: 01012345678",
    numeric: true,
  },
  { name: "carrier", kind: "CARRIER", label: "통신사", options: CARRIERS },
  { name: "app", kind: "APP", label: "인증 앱" },
] as const satisfies readonly {
  name: string;
  kind: IdentityKind;
  label: string;
  placeholder?: string;
  numeric?: boolean;
  /** 있으면 글자 대신 이 가운데 하나를 고른다. */
  options?: readonly { value: string; label: string }[];
}[];

const PATH = "/api/me/identity";
const JSON_HEADERS = { "Content-Type": "application/json" };

export function fetchMyIdentity(): Promise<Response> {
  return fetch(PATH, { cache: "no-store" });
}

export function saveMyIdentity(
  patch: Record<string, string>,
): Promise<Response> {
  return fetch(PATH, {
    method: "PATCH",
    headers: JSON_HEADERS,
    body: JSON.stringify(patch),
  });
}

export function deleteMyIdentity(): Promise<Response> {
  return fetch(PATH, { method: "DELETE" });
}

export function setMyIdentityEnabled(enabled: boolean): Promise<Response> {
  return fetch(`${PATH}/enabled`, {
    method: "PUT",
    headers: JSON_HEADERS,
    body: JSON.stringify({ enabled }),
  });
}

/** 적은 칸만 담은 본문이다. 비워 둔 칸은 보내지 않아 저장한 값이 그대로 남는다. */
export function identityPatch(form: FormData): Record<string, string> {
  const patch: Record<string, string> = {};
  for (const { name } of IDENTITY_FIELDS) {
    const value = form.get(name);
    if (typeof value === "string" && value.trim() !== "")
      patch[name] = value.trim();
  }
  return patch;
}

/** 화면에 값을 보이지 않지만 저장된 칸의 이름이다. */
export function hiddenSavedLabels(identity: MyIdentity): string[] {
  const shown: readonly IdentityKind[] = ["NAME", "PHONE", "APP"];
  return IDENTITY_FIELDS.filter(
    (field) =>
      !shown.includes(field.kind) && identity.saved.includes(field.kind),
  ).map((field) => field.label);
}
