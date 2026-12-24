import type { ThemePackName } from "@/themes/generated/theme-packs";

/** 응답이 이 시간 안에 오지 않으면 저장하지 못한 것으로 본다. 기다리는 다음 선택이 멈춰 있지 않게 한다. */
const SAVE_TIMEOUT_MS = 10_000;

/** 쿠키는 응답 헤더로만 바뀌므로 응답을 받지 못했으면 저장되지 않은 것이다. */
async function put(url: string, body: unknown): Promise<boolean> {
  const response = await fetch(url, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
    // 고르자마자 새로 고치거나 닫아도 보낸 요청은 끝까지 간다.
    keepalive: true,
    signal: AbortSignal.timeout(SAVE_TIMEOUT_MS),
  });
  return response.ok;
}

export function saveThemePack(themePack: ThemePackName): Promise<boolean> {
  return put("/api/appearance/theme-pack", { themePack });
}

export function saveTransparency(reduced: boolean): Promise<boolean> {
  return put("/api/appearance/transparency", { reduced });
}
