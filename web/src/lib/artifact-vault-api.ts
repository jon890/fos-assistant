import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered } from "@/lib/contract-fields";
import { describeFailure } from "@/components/error-message";

/** 「내 파일」(보관함)의 서버 라우트를 부른다. 실패를 문구로 바꾸는 일은 부르는 쪽이 한다. */

/** 보관본 하나의 종류다. 받는 형식이 아닌 옛 보관본은 종류가 없다. */
export type VaultItemKind = "IMAGE" | "DOCUMENT" | "TABLE";

/** 목록 조건의 종류다. `FILE` 은 그림이 아닌 모든 보관본(종류가 없는 옛 보관본 포함)이고 파일 묶음의 「전체」 다. */
export type VaultKind = VaultItemKind | "FILE";

/**
 * 「내 파일」 의 파일 하나다. `vaultedAt` 은 ISO-8601 문자열이다.
 *
 * 묶음이면 `path` 는 고른 HTML 이고 `byteSize` 는 묶음 전체, `fileCount` 는 그 HTML 을 센 파일 수다.
 */
export type VaultItem = {
  id: number;
  path: string;
  byteSize: number;
  fileCount: number;
  vaultedAt: string;
  /** 비서가 붙인 제목이다. 없으면 null 이고 화면이 파일 이름을 쓴다. */
  title: string | null;
  /** 한 줄 설명이다. 없으면 null 이다 */
  description: string | null;
  /** `IMAGE`, `DOCUMENT`, `TABLE` 가운데 하나다. 받는 형식이 아닌 옛 보관본이면 null 이다 */
  kind: VaultItemKind | null;
  /** 파일이 나온 대화의 공개 식별자다. 대화를 지웠으면 null 이다 */
  conversationId: string | null;
  /** 그 대화의 제목이다. 대화를 지웠으면 null 이다 */
  conversationTitle: string | null;
  /** 사용자가 작업 폴더에서 가져왔다. 참이면 나온 대화가 없다 */
  fromWorkspace: boolean;
};

/** 파일이 있어 고를 수 있는 에이전트다. `key` 를 목록 조건 `agent` 로 돌려준다. */
export type VaultAgent = {
  key: string;
  /** 지운 에이전트면 null 이다 */
  name: string | null;
};

/** `GET /api/artifact-vault` 의 응답이다. 한 쪽과 용량, 고를 수 있는 에이전트다. */
export type VaultList = {
  items: VaultItem[];
  /** 다음 쪽을 읽을 때 `before` 로 줄 값이다. 없으면 null 이다 */
  nextCursor: number | null;
  usedBytes: number;
  quotaBytes: number;
  /** 남은 용량이 파일 하나 상한보다 작다 */
  full: boolean;
  /** 지금 파일이 있는 에이전트다. 목록 조건과 상관없다 */
  agents: VaultAgent[];
};

/** 용량 칸이다. 목록과 여러 개 지우기 응답에 같은 뜻으로 있다. */
export type VaultUsage = Pick<VaultList, "usedBytes" | "quotaBytes" | "full">;

/** 목록 한 쪽의 조건이다. 빈 값은 보내지 않는다. */
export type VaultQuery = {
  kind?: VaultKind | null;
  q?: string;
  conversation?: string | null;
  /** 고른 에이전트의 `key` 다 */
  agent?: string | null;
  before?: number | null;
  /** 한 쪽의 줄 수다. 비우면 Control Plane 의 기본값이다 */
  limit?: number;
};

/** 이 화면에서만 뜻이 정해지는 오류 코드의 문구다. */
export const VAULT_ERRORS: Record<string, string> = {
  ARTIFACT_VAULT_UNSUPPORTED: "이 결과물은 보관할 수 없어요.",
  ARTIFACT_VAULT_FULL:
    "내 파일 용량이 가득 찼어요. 안 쓰는 파일을 지운 뒤 다시 보관해 주세요.",
  ARTIFACT_VAULT_UNAVAILABLE:
    "지금은 보관하거나 열 수 없어요. 잠시 뒤 다시 시도해 주세요.",
  ARTIFACT_NOT_FOUND: "이미 지웠거나 없는 파일이에요.",
  ARTIFACT_GONE: "보관 기간이 지나 원본이 지워진 결과물이에요.",
};

const BUNDLE_REASONS: Record<string, string> = {
  outside_address: "이 외부 주소는 보관할 수 없어요.",
  data_address: "data 주소는 보관할 수 없어요.",
  invalid_path: "대화 폴더 안의 파일을 가리키는 경로가 아니에요.",
  invalid_css_reference: "CSS에서 읽을 수 없는 참조예요.",
  unsupported_file: "보관할 수 없는 파일 형식이에요.",
  invalid_text: "UTF-8로 읽을 수 없는 파일이에요.",
  missing_file: "결과물이 불러오는 파일을 찾지 못했어요.",
  changed_file: "보관하는 사이 파일이 바뀌었어요. 다시 눌러 주세요.",
  reserved_path: "보관본이 이미지에 사용하는 경로예요.",
  file_too_large: "이 파일이 크기 한도를 넘었어요.",
  bundle_too_large: "이 파일을 넣으면 묶음의 크기 한도를 넘어요.",
  too_many_files: "이 파일을 넣으면 묶음의 파일 수 한도를 넘어요.",
  too_many_images: "이 이미지를 넣으면 외부 이미지 수 한도를 넘어요.",
  download_timeout: "외부 이미지를 받는 데 시간이 너무 오래 걸렸어요.",
  image_blocked: "서버에서 접근할 수 없는 이미지 주소예요.",
  image_https_required: "HTTPS 주소의 이미지만 보관할 수 있어요.",
  image_no_image: "보관할 수 있는 이미지 형식이 아니에요.",
  image_too_large: "외부 이미지가 크기 한도를 넘었어요.",
  image_failed: "외부 이미지를 내려받지 못했어요.",
};

export async function describeVaultFailure(
  response: Response,
): Promise<string> {
  const body = await response
    .clone()
    .json()
    .catch(() => null);
  if (
    body?.code === "ARTIFACT_VAULT_UNSUPPORTED" &&
    typeof body.reason === "string" &&
    Object.hasOwn(BUNDLE_REASONS, body.reason)
  ) {
    const message = BUNDLE_REASONS[body.reason];
    return typeof body.reference === "string"
      ? `${message} ${body.reference}`
      : message;
  }
  return describeFailure(response, VAULT_ERRORS);
}

/** 「내 파일」 목록 한 쪽을 읽는다. 성공하면 본문이 {@link VaultList} 다. */
export function fetchVaultItems(query: VaultQuery = {}): Promise<Response> {
  const params = new URLSearchParams();
  if (query.kind) params.set("kind", query.kind);
  if (query.q && query.q.trim() !== "") params.set("q", query.q.trim());
  if (query.conversation) params.set("conversation", query.conversation);
  if (query.agent) params.set("agent", query.agent);
  if (query.before != null) params.set("before", String(query.before));
  if (query.limit != null) params.set("limit", String(query.limit));
  const suffix = params.size > 0 ? `?${params}` : "";
  return fetch(`/api/artifact-vault${suffix}`, { cache: "no-store" });
}

/** 파일 하나를 읽는다. 성공하면 본문이 {@link VaultItem} 이다. */
export function fetchVaultItem(id: number): Promise<Response> {
  return fetch(`/api/artifact-vault/${id}`, { cache: "no-store" });
}

/** 글 파일의 본문을 받는다. 미리보기가 글자로 그린다. */
export function fetchVaultContent(id: number): Promise<Response> {
  return fetch(vaultContentUrl(id), { cache: "no-store" });
}

/** 대화 결과물 하나를 보관한다. 성공하면 본문이 {@link VaultItem} 이다. */
export function vaultArtifact(
  conversationId: string,
  path: string,
): Promise<Response> {
  return fetch("/api/artifact-vault", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ conversationId, path }),
  });
}

/** 결과물 하나의 자동 보관 상태다. `ChatDtos.ArtifactView.autoVault` 와 같은 값이다. 대상이 아니면 null 이다. */
export type AutoVaultState =
  | "PENDING"
  | "RUNNING"
  | "DONE"
  | "SKIPPED"
  | "FAILED";

/** `POST /api/artifact-vault/auto/retry` 의 응답이다. `error` 는 실패일 때의 오류 코드다. */
export type AutoVaultStatus = {
  state: AutoVaultState | null;
  error: string | null;
};

/** 자동 보관이 실패한 결과물을 다시 보관한다. 성공하면 본문이 {@link AutoVaultStatus} 다. */
export function retryAutoVault(
  conversationId: string,
  messageId: number,
  path: string,
): Promise<Response> {
  return fetch("/api/artifact-vault/auto/retry", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ conversationId, messageId, path }),
  });
}

export function deleteVaultItem(id: number): Promise<Response> {
  return fetch(`/api/artifact-vault/${id}`, { method: "DELETE" });
}

/**
 * `POST /api/artifact-vault/bulk-delete` 의 응답이다. 이미 없거나 내 것이 아닌 번호도 `deleted` 에 든다.
 * 용량 칸은 지운 뒤의 값이고 목록 응답의 같은 칸과 뜻이 같다.
 */
export type VaultBulkDeleteResult = VaultUsage & {
  deleted: number[];
  failed: number[];
};

/** 여러 개를 한꺼번에 지운다. 서로 다른 번호 100개까지다. 성공하면 본문이 {@link VaultBulkDeleteResult} 다. */
export function bulkDeleteVaultItems(ids: number[]): Promise<Response> {
  return fetch("/api/artifact-vault/bulk-delete", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ ids }),
  });
}

/** 보관본 뿌리 파일의 본문 주소다. `download` 면 내려받기다. */
export function vaultContentUrl(id: number, download = false): string {
  return `/api/artifact-vault/${id}/content${download ? "?download=1" : ""}`;
}

/**
 * 보관본 안의 파일 주소다. 묶음 HTML 을 이 주소로 열면 HTML 이 상대 주소로 부르는 사진과 스타일도 같은 보관본 안에서 열린다.
 */
export function vaultFileUrl(id: number, path: string): string {
  return `/api/artifact-vault/${id}/files/${path
    .split("/")
    .map(encodeURIComponent)
    .join("/")}`;
}

/** 묶음 전체를 zip 으로 내려받는 주소다. */
export function vaultArchiveUrl(id: number): string {
  return `/api/artifact-vault/${id}/archive`;
}

/** 사진 보관본인지 경로의 확장자로 가린다. */
export function isVaultImage(path: string): boolean {
  return /\.(png|jpe?g|gif|webp)$/i.test(path);
}

type S = components["schemas"];

/** 위 화면 타입이 계약의 내 파일 칸을 모두 받는지 타입 검사가 본다 */
export const VAULT_CONTRACT_FIELDS: [
  ContractFieldsCovered<S["VaultListView"], VaultList>,
  ContractFieldsCovered<S["VaultItemView"], VaultItem>,
  ContractFieldsCovered<S["VaultAgentView"], VaultAgent>,
  ContractFieldsCovered<S["AutoVaultStatusView"], AutoVaultStatus>,
  ContractFieldsCovered<S["VaultBulkDeleteView"], VaultBulkDeleteResult>,
] = [{}, {}, {}, {}, {}];
