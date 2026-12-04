/**
 * Hermes 가 공개 문서에서 쓰는 provider slug 와 화면에 그릴 이름이다.
 * 실행 기록 화면에는 Hermes 목록이 없어 이 표로 바꾼다. 새 provider 가 생기면 한 줄을 더한다.
 */
const PROVIDER_LABELS: Record<string, string> = {
  "openai-codex": "ChatGPT 구독",
  openai: "OpenAI",
  anthropic: "Anthropic",
  openrouter: "OpenRouter",
  nvidia: "NVIDIA",
  google: "Google",
  gemini: "Google Gemini",
};

/**
 * 표에 있는 provider id 만 화면에 그릴 이름으로 바꾼다. 모르는 id 와 빈 값은 null 이다.
 * 관리자의 숨김 편집처럼 모르는 id 를 그대로 보여야 하는 자리가 쓴다.
 */
export function knownProviderLabel(
  provider: string | null | undefined,
): string | null {
  const id = provider?.trim();
  if (!id) return null;
  return Object.hasOwn(PROVIDER_LABELS, id) ? PROVIDER_LABELS[id] : null;
}

/** provider id 를 화면에 그릴 이름으로 바꾼다. 모르는 id 는 「다른 제공사」 다. 비어 있으면 null 이다. */
export function providerLabel(
  provider: string | null | undefined,
): string | null {
  if (!provider?.trim()) return null;
  return knownProviderLabel(provider) ?? "다른 제공사";
}

/**
 * 실행 기록 한 줄의 provider 이름이다. 서버가 개인 구독 선언의 이름(`providerLabel`)을 실었으면 그것을 쓰고,
 * 없으면 provider id 를 이 표로 바꾼다(Claude 구독 설계 「비용 기록」).
 */
export function executionProviderLabel(row: {
  provider?: string | null;
  providerLabel?: string | null;
}): string | null {
  return row.providerLabel?.trim()
    ? row.providerLabel
    : providerLabel(row.provider);
}

/**
 * 관리자 「모델」 화면의 공용 범주 이름이다. 관리자가 정한 이름이 있으면 그것이다. 없으면 채운 첫 칸의 provider
 * 표시 이름이고, 그 칸이 provider 를 비운 옛 정의이거나 표가 모두 비었으면 「기본 모델」 이다(Claude 구독 스펙 REQ16).
 */
export function sharedCategoryName(
  sharedName: string | null | undefined,
  nameSource: string | null | undefined,
): string {
  if (sharedName?.trim()) return sharedName;
  return providerLabel(nameSource) ?? "기본 모델";
}
