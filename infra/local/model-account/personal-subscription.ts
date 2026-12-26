// 사용자가 기본 슬롯의 web 에 넣은 Claude 구독 토큰을, 로컬 슬롯의 판단 실행과 평가도 쓰게 나눠 넣는다.
// 제품은 개인 구독을 본인 대화에만 쓴다. 로컬 검증만 예외로 한다(사용자 결정 2026-12-20). 까닭은 infra/local/README.md 의 "모델 계정" 이 갖는다.
//
// 토큰 값은 출력하지 않고, 파일에 따로 남기지 않고, 명령 인자로 넘기지 않는다. 나눠 넣었는지는 값의 해시로만 기억한다.
import { createHash } from "node:crypto";
import { existsSync, readFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

import { LocalApiError, type call } from "../shared/api.ts";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "../../..");

/** 구독의 이름과 토큰 자리는 제품의 provider 선언이 원본이다. */
const DECLARATION = JSON.parse(
  readFileSync(
    join(ROOT, "hermes/model-providers/claude-subscription/provider.json"),
    "utf-8",
  ),
) as {
  id: string;
  hermesProvider: string;
  credential: { env: string };
};

/**
 * 판단과 평가가 쓸 구독과 모델이다. 한도를 아끼려고 Sonnet 을 쓴다(사용자 결정 2026-12-20).
 * 모델은 목록을 아직 읽지 못했을 때만 쓰는 별칭이다. Claude Code 가 자기가 아는 최신 Sonnet 으로 바꿔 부른다.
 */
export const SUBSCRIPTION = {
  id: DECLARATION.id,
  provider: DECLARATION.hermesProvider,
  model: "sonnet",
} as const;

/**
 * Claude 범주를 처음 켤 때 단계마다 채우는 모델과 추론 강도다. 화면과 결제 내역 판정은 INSTANT 를 쓴다.
 * 운영과 다른 모델로 판정하면 로컬에서 통과한 판정이 운영에서 틀리므로 운영의 값을 이름으로 고정한다.
 */
export const CLAUDE_TIERS: Record<
  string,
  { model: string; reasoningEffort: string }
> = {
  INSTANT: { model: "claude-haiku-5-5", reasoningEffort: "high" },
  MEDIUM: { model: "claude-sonnet-5-6", reasoningEffort: "medium" },
  HIGH: { model: "claude-sonnet-5-6", reasoningEffort: "high" },
};

/** 슬롯에 설치된 Claude Code 가 아는 Sonnet 이다. 관리자가 직접 추가한 이름은 보지 않는다. 목록이 없으면 undefined 다. */
export const listedSonnet = (personal: PersonalCategory[] | undefined) =>
  personal
    ?.find((it) => it.id === SUBSCRIPTION.id)
    ?.models?.find(
      (it) => it.source === "LISTED" && it.id.startsWith("claude-sonnet-"),
    )?.id;

/** 첫 관리자의 profile 이다(application-local.yml). 사용자가 web 에 넣은 토큰을 제품이 이 profile 에 쓴다. */
const ADMIN_PROFILE = "local-admin";
/** 답 중에 보낸 글을 판단하는 profile 이다(application.yml 의 judge-profile). 주인이 없어 제품이 토큰을 넣지 않는다. */
const JUDGE_PROFILE = "fos-mid-turn-judge";

function readToken(hermesHome: string, profile: string): string | undefined {
  const file = join(hermesHome, "profiles", profile, ".env");
  if (!existsSync(file)) return undefined;
  const prefix = `${DECLARATION.credential.env}=`;
  const line = readFileSync(file, "utf-8")
    .split("\n")
    .find((it) => it.startsWith(prefix));
  return line?.slice(prefix.length).replace(/^["']|["']$/g, "") || undefined;
}

/**
 * 그 설정의 profile 이 Claude 로 돌 준비가 됐는지다. 대시보드 plugin 이 토큰과 플러그인을 넣은 뒤 남기는 표식으로 본다.
 * 제품은 비공개 에이전트에만 토큰을 넣으므로 그룹 공개 에이전트에는 표식이 없다. root 는 표식을 두지 않는 자리라 늘 참이다.
 */
export function readyForSubscription(
  hermesHome: string,
  config: string,
): boolean {
  return (
    config === "config.yaml" ||
    existsSync(
      join(
        hermesHome,
        dirname(config),
        `.fos-model-provider-${SUBSCRIPTION.id}.json`,
      ),
    )
  );
}

/** 사용자가 기본 슬롯에 넣은 토큰이다. 없으면 undefined 다. */
export function sourceToken(sourceHome: string): string | undefined {
  return readToken(sourceHome, ADMIN_PROFILE);
}

/** 대시보드 plugin 의 토큰 경로를 부른다. 본문에 토큰이 있으므로 표준 입력으로만 넘긴다. */
export type JudgeWriter = (
  method: "PUT" | "DELETE",
  body: Record<string, string>,
) => void;

export type Account = { name: string; token: () => string };

/** `GET /ai-subscriptions` 의 한 줄에서 쓰는 칸이다. 토큰을 넣지 않았으면 `credential` 이 없다. */
type Subscription = { provider: string; credential?: object | null };

/** 쓰기 시작했지만 끝났는지 아직 모르는 기록의 앞머리다. */
const PENDING = "pending:";

const hashOf = (value: string) =>
  createHash("sha256").update(value).digest("hex");

/**
 * 이 슬롯의 계정들과 판정 profile 을 토큰에 맞춘다. 토큰이 없어졌으면 앞서 넣은 것을 지운다.
 * `shared` 는 계정마다 넣은 값의 해시다. 이 함수가 고치고, 쓰기 전과 뒤에 `save` 를 부른다. 이미 같은 값이 있으면 쓰지 않는다.
 * 쓰기 전에 남기는 기록에는 PENDING 을 붙인다. 응답을 받기 전에 끊겨도 다음에 다시 넣고, 토큰을 지울 때 그 사본을 빠뜨리지 않는다.
 * 평가 사용자는 첫 평가 때 생기므로, 아직 없는 계정(401, 403)은 건너뛰고 다음 주기에 다시 본다.
 */
export async function shareSubscription(
  token: string | undefined,
  shared: Record<string, string>,
  hermesHome: string,
  accounts: Account[],
  request: typeof call,
  judge: JudgeWriter,
  save: () => void,
): Promise<void> {
  const write = async (name: string, change: () => Promise<void> | void) => {
    if (hash !== undefined) {
      shared[name] = PENDING + hash;
      save();
    }
    await change();
    if (hash === undefined) delete shared[name];
    else shared[name] = hash;
    save();
  };
  const hash = token === undefined ? undefined : hashOf(token);
  for (const { name, token: signIn } of accounts) {
    if (hash === undefined && !shared[name]) continue;
    const auth = signIn();
    const read = await request(auth, "GET", "/ai-subscriptions");
    if (read.status === 401 || read.status === 403) continue;
    if (!read.ok)
      throw new LocalApiError(
        `${name} 의 AI 구독을 읽지 못했다 (HTTP ${read.status})`,
      );
    const stored = ((await read.json()) as Subscription[]).some(
      (it) => it.provider === SUBSCRIPTION.id && it.credential,
    );
    const upToDate =
      hash === undefined ? !stored : stored && shared[name] === hash;
    const change = async () => {
      if (upToDate) return;
      const saved = await request(
        auth,
        hash === undefined ? "DELETE" : "PUT",
        `/ai-subscriptions/${SUBSCRIPTION.id}`,
        hash === undefined ? undefined : { value: token },
      );
      if (!saved.ok)
        throw new LocalApiError(
          `${name} 의 AI 구독을 맞추지 못했다 (HTTP ${saved.status})`,
        );
    };
    if (!upToDate || hash === undefined) await write(name, change);
  }
  if (existsSync(join(hermesHome, "profiles", JUDGE_PROFILE))) {
    const current = readToken(hermesHome, JUDGE_PROFILE);
    const target = { profile: JUDGE_PROFILE, provider: SUBSCRIPTION.id };
    if (token !== undefined && hash !== undefined) {
      if (current !== token)
        await write(JUDGE_PROFILE, () =>
          judge("PUT", {
            ...target,
            value: token,
            revision: hash.slice(0, 16),
          }),
        );
    } else if (shared[JUDGE_PROFILE])
      await write(JUDGE_PROFILE, () => {
        if (current !== undefined) judge("DELETE", target);
      });
  }
}

export type PersonalCategory = {
  id: string;
  installable: boolean;
  enabled: boolean;
  models?: { id: string; source: "LISTED" | "ADDED" }[];
  tiers: { tier: string; model?: string | null }[];
};

/**
 * 한 번도 정하지 않은 Claude 범주를 켜는 저장 값이다. 켜지 않으면 web 설정에 "AI 구독" 이 보이지 않고 토큰도 받지 않는다.
 * 관리자가 단계를 정해 둔 범주는 켜고 끈 것과 상관없이 건드리지 않는다.
 * 모델 목록을 아직 읽지 못했으면 켜지 않고 다음 주기에 다시 본다.
 * 목록을 읽었는데 채울 모델이 없으면 다른 모델로 채우지 않고 까닭(`problem`)을 돌려준다.
 */
export function categoryToEnable(
  personal: PersonalCategory[] | undefined,
): { enable: object } | { problem: string } | undefined {
  const found = personal?.find((it) => it.id === SUBSCRIPTION.id);
  if (
    !found?.installable ||
    found.enabled ||
    found.tiers.some((it) => it.model)
  )
    return undefined;
  const models = found.models ?? [];
  const missing = [
    ...new Set(Object.values(CLAUDE_TIERS).map((it) => it.model)),
  ].filter((name) => !models.some((it) => it.id === name));
  if (missing.length > 0)
    return models.some((it) => it.source === "LISTED")
      ? {
          problem: `Claude 범주를 켜지 못했다. 이 슬롯의 Claude Code 모델 목록에 ${missing.join(", ")} 이 없다. infra/local/claude-code/package.json 의 버전과 personal-subscription.ts 의 CLAUDE_TIERS 를 맞춘다`,
        }
      : undefined;
  return {
    enable: {
      [SUBSCRIPTION.id]: {
        enabled: true,
        tiers: found.tiers.map(({ tier }) => ({ tier, ...CLAUDE_TIERS[tier] })),
      },
    },
  };
}
