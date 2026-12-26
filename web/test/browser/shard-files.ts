import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

// 2026-12-26 전체 검사 다섯 실행의 데스크톱 폭 평균 초다. 그날 줄인 다섯 파일(activity-panel, admin-area, approval-retry, task-card,
// touch-target)은 줄인 뒤 로컬에서 세 번 잰 가운데 값이다. 한 테스트가 여러 조건을 이어 보거나 응답을 오래 기다려
// 테스트 수만으로는 시간을 가늠하기 어려운 파일만 보정한다.
const seconds = new Map([
  ["login-card-place.spec.ts", 73],
  ["login-card.spec.ts", 38],
  ["observe-running.spec.ts", 18],
  ["purchase-choice-card.spec.ts", 37],
  ["touch-target.spec.ts", 29],
  ["login-card-provider.spec.ts", 26],
  ["skills.spec.ts", 25],
  ["ask-card.spec.ts", 24],
  ["chat-send-network-safety.spec.ts", 23],
  ["chat-queue.spec.ts", 22],
  ["chat-steer.spec.ts", 22],
  ["handoff-side-panel.spec.ts", 19],
  ["task-card.spec.ts", 19],
  ["my-files.spec.ts", 18],
  ["briefing-resume.spec.ts", 17],
  ["large-text.spec.ts", 16],
  ["shared-quota.spec.ts", 16],
  ["approval-card.spec.ts", 15],
  ["purchase-approval-card.spec.ts", 15],
  ["purchase-steps.spec.ts", 15],
  ["todo-recommend.spec.ts", 15],
  ["assistant-presence.spec.ts", 15],
  ["agent-connections.spec.ts", 14],
  ["flow-progress.spec.ts", 14],
  ["login-card-screen.spec.ts", 14],
  ["simple-auth-card.spec.ts", 14],
  ["motion.spec.ts", 14],
  ["proactive-check.spec.ts", 14],
  ["chat.spec.ts", 13],
  ["chat-paging.spec.ts", 13],
  ["workspace-pages.spec.ts", 13],
  ["open-ask-cards.spec.ts", 13],
  ["stop.spec.ts", 13],
  ["connection-card.spec.ts", 12],
  ["todo-screen.spec.ts", 12],
  ["admin-area.spec.ts", 12],
  ["chat-attachment.spec.ts", 12],
  ["result-card.spec.ts", 11],
  ["design-tokens.spec.ts", 11],
  ["artifact.spec.ts", 10],
  ["connections-list.spec.ts", 10],
  ["page-frame.spec.ts", 10],
  ["sign-out.spec.ts", 10],
  ["work-in-view.spec.ts", 10],
  ["work-strip.spec.ts", 10],
  ["connector-card.spec.ts", 9],
  ["warm-chat-screen.spec.ts", 9],
  ["work-report.spec.ts", 9],
  ["briefing-settings.spec.ts", 9],
  ["activity-progress.spec.ts", 9],
  ["chat-delivery-retry.spec.ts", 9],
  ["shell.spec.ts", 9],
  ["workspace-files.spec.ts", 9],
  ["activity-panel.spec.ts", 9],
  ["briefing-web-services.spec.ts", 8],
  ["answer-versions.spec.ts", 8],
  ["skill-command.spec.ts", 8],
  ["message-list-follow.spec.ts", 7],
  ["approval-retry.spec.ts", 6],
]);

/**
 * 서버를 부르지 않아 `pnpm test:browser:pure` 가 따로 돌리는 spec 이다. CI 에서는 `browser-pure` job 이 돌리므로 shard 에 넣지 않는다.
 * 넣는 기준은 README 의 「서버 없는 spec」 이 갖는다.
 */
export const PURE_SPECS = [
  "avatar-packs.spec.ts",
  "page-read-script.spec.ts",
  "payment-keypad.spec.ts",
  "login-form-script.spec.ts",
  "login-keep-dialog.spec.ts",
  "login-keep-script.spec.ts",
  "login-screen-script.spec.ts",
  "provider-targets.spec.ts",
];

/** 휴대폰 폭에서도 돌릴 테스트의 제목 끝에 붙이는 태그다. 표시가 없는 테스트는 데스크톱에서만 돈다. */
export const BOTH_WIDTH_TAG = "@both";
export const BOTH_WIDTHS = new RegExp(BOTH_WIDTH_TAG);
// 제목 글자 끝에 붙은 태그만 센다.
const TAGGED_TITLE_END = / @both["'`]/g;

/** spec 하나의 데스크톱 폭 예상 초와, 그 가운데 휴대폰 폭에서도 도는 `@both` 테스트의 몫(0~1)이다. */
function specCost(name: string, text: string) {
  const tests = Math.max(1, text.split("test(").length - 1);
  const tagged = text.match(TAGGED_TITLE_END)?.length ?? 0;
  return {
    desktop: seconds.get(name) ?? tests,
    bothShare: Math.min(1, tagged / tests),
  };
}

/** spec 하나를 두 폭에서 돌리는 예상 초다. 데스크톱은 모든 테스트를, 휴대폰은 `@both` 테스트만 돈다. */
export function specSeconds(name: string, text: string) {
  const { desktop, bothShare } = specCost(name, text);
  return desktop * (1 + bothShare);
}

/**
 * 긴 파일부터 지금까지 예상 시간이 가장 짧은 묶음에 넣는다. 새 파일도 빠지지 않는다.
 * `bothWidthsOnly` 면 `@both` 를 단 테스트가 있는 파일만 나누고, 파일 시간을 그 테스트의 몫만큼 줄여 센다.
 */
export function shardFiles(
  dir: string,
  shard: string | undefined,
  { bothWidthsOnly = false } = {},
) {
  if (!shard) return "*.spec.ts";
  const [index, count] = shard.split("/").map(Number);
  if (!/^\d+\/\d+$/.test(shard) || index < 1 || index > count)
    throw new Error(`브라우저 shard 번호가 잘못됐다: ${shard}`);
  const files = readdirSync(dir, { recursive: true })
    .filter((name) => name.endsWith(".spec.ts") && !PURE_SPECS.includes(name))
    .sort()
    .map((name) => {
      const { desktop, bothShare } = specCost(
        name,
        readFileSync(join(dir, name), "utf8"),
      );
      return { name, weight: bothWidthsOnly ? desktop * bothShare : desktop };
    })
    .filter((file) => file.weight > 0)
    .sort((a, b) => b.weight - a.weight);
  const groups = Array.from({ length: count }, () => ({
    weight: 0,
    files: [] as RegExp[],
  }));
  for (const file of files) {
    const group = groups.reduce((a, b) => (a.weight <= b.weight ? a : b));
    group.files.push(new RegExp(`^${RegExp.escape(join(dir, file.name))}$`));
    group.weight += file.weight;
  }
  return groups[index - 1].files;
}
