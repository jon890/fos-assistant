import { shownAvatarPack } from "@/avatars/avatar-choice";
import type { AvatarPackName } from "@/avatars/generated/avatar-packs";
import { knownThemePack } from "@/themes/appearance";
import { DEFAULT_THEME_PACK } from "@/themes/default-theme-pack";
import type { ThemePackName } from "@/themes/generated/theme-packs";

/** 응답이 이 시간 안에 오지 않으면 받지 못한 것으로 본다. 기다리는 다음 선택이 멈춰 있지 않게 한다. */
const TIMEOUT_MS = 10_000;

function put(url: string, body: unknown): Promise<Response> {
  return fetch(url, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
    // 고르자마자 새로 고치거나 닫아도 보낸 요청은 끝까지 간다.
    keepalive: true,
    signal: AbortSignal.timeout(TIMEOUT_MS),
  });
}

/** 계정에 저장된 팩의 이름을 읽는다. 읽지 못했거나 고른 적이 없으면 `null` 이다. */
async function readAccountPack(
  field: "themePack" | "avatarPack",
): Promise<string | null> {
  const response = await fetch("/api/me", {
    cache: "no-store",
    signal: AbortSignal.timeout(TIMEOUT_MS),
  });
  if (!response.ok) return null;
  const name = ((await response.json()) as Record<string, unknown>)[field];
  return typeof name === "string" ? name : null;
}

/**
 * 고른 팩을 저장하고, 저장돼 있는 팩을 준다. 거절당했으면 `null` 이다. 응답을 받지 못했거나 서버가 5xx 로 답하면 저장됐는지
 * 몰라 계정의 값을 한 번 읽는다. 읽은 팩이 목록에 없으면 첫 화면처럼 기본 팩이다.
 */
async function savePack<Name extends string>(
  url: string,
  field: "themePack" | "avatarPack",
  pack: Name,
  shown: (name: string) => Name,
): Promise<Name | null> {
  const response = await put(url, { [field]: pack }).catch(() => null);
  if (response?.ok) return pack;
  if (response !== null && response.status < 500) return null;
  const stored = await readAccountPack(field);
  return stored === null ? null : shown(stored);
}

export async function saveThemePack(
  themePack: ThemePackName,
): Promise<ThemePackName | null> {
  return savePack(
    "/api/appearance/theme-pack",
    "themePack",
    themePack,
    (name) => knownThemePack(name) ?? DEFAULT_THEME_PACK,
  );
}

export async function saveAvatarPack(
  avatarPack: AvatarPackName,
): Promise<AvatarPackName | null> {
  return savePack(
    "/api/appearance/avatar-pack",
    "avatarPack",
    avatarPack,
    shownAvatarPack,
  );
}

/** 이 기기의 쿠키를 계정에 맞추고 계정의 팩을 준다. 맞추지 못했으면 `null` 이다. */
export async function alignThemePack(): Promise<ThemePackName | null> {
  const response = await fetch("/api/appearance/theme-pack/align", {
    method: "POST",
    signal: AbortSignal.timeout(TIMEOUT_MS),
  });
  if (!response.ok) return null;
  const { themePack } = (await response.json()) as { themePack?: unknown };
  return knownThemePack(themePack);
}

/** 쿠키는 응답 헤더로만 바뀌므로 응답을 받지 못했으면 저장되지 않은 것이다. */
export async function saveTransparency(
  reduced: boolean,
): Promise<boolean | null> {
  const response = await put("/api/appearance/transparency", { reduced });
  return response.ok ? reduced : null;
}
