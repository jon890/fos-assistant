import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

// 2026-12-27 main 전체 실행의 데스크톱 폭 초다. 그 뒤 테스트를 줄인 파일은 PR CI 에서 잰 값을, 같은 실행에서 잰 고치지 않은 여섯 파일의
// 비율(0.78)로 나눠 main 실행의 속도에 맞춘 추정이다. 테스트 수만으로는 시간을 가늠하기 어려워 5초 이상 걸리는 파일만 적는다.
const seconds = new Map([
  ["purchase-choice-card.spec.ts", 47],
  ["touch-target.spec.ts", 38],
  ["login-card.spec.ts", 35],
  ["work-card.spec.ts", 26],
  ["handoff-card.spec.ts", 23],
  ["chat-stale-screen.spec.ts", 22],
  ["my-files.spec.ts", 22],
  ["task-card.spec.ts", 21],
  ["login-card-provider.spec.ts", 20],
  ["shell.spec.ts", 19],
  ["shared-quota.spec.ts", 19],
  ["model-choice.spec.ts", 19],
  ["large-text.spec.ts", 17],
  ["open-ask-cards.spec.ts", 17],
  ["purchase-steps.spec.ts", 17],
  ["ask-card.spec.ts", 17],
  ["admin-area.spec.ts", 16],
  ["handoff-side-panel.spec.ts", 15],
  ["memory.spec.ts", 15],
  ["memory-capture.spec.ts", 14],
  ["chat-delegation-wake.spec.ts", 14],
  ["connector-connection.spec.ts", 14],
  ["observe-running.spec.ts", 14],
  ["activity-panel.spec.ts", 14],
  ["login-card-screen.spec.ts", 14],
  ["appearance-account.spec.ts", 13],
  ["login-card-verification.spec.ts", 13],
  ["admin-quality.spec.ts", 13],
  ["workspace-pages.spec.ts", 13],
  ["delegated-ask.spec.ts", 13],
  ["login-card-face.spec.ts", 13],
  ["chat-steer.spec.ts", 13],
  ["usage.spec.ts", 13],
  ["composer-send-flow.spec.ts", 12],
  ["profile.spec.ts", 12],
  ["chat-reply.spec.ts", 12],
  ["user-browser-screen.spec.ts", 12],
  ["design-tokens.spec.ts", 12],
  ["purchase-approval-card.spec.ts", 12],
  ["plan-preview.spec.ts", 12],
  ["connector-card.spec.ts", 12],
  ["room-follow-ups.spec.ts", 12],
  ["tasks.spec.ts", 12],
  ["work-strip.spec.ts", 12],
  ["chat-queue.spec.ts", 11],
  ["activity-progress.spec.ts", 11],
  ["push-settings.spec.ts", 11],
  ["agent-lifecycle.spec.ts", 11],
  ["agent-avatar-motion.spec.ts", 11],
  ["work-report.spec.ts", 11],
  ["skills.spec.ts", 11],
  ["chat-delivery-retry.spec.ts", 11],
  ["agent-avatar-name.spec.ts", 11],
  ["start-screen.spec.ts", 11],
  ["connection-card.spec.ts", 11],
  ["chat-paging.spec.ts", 10],
  ["approval-card.spec.ts", 10],
  ["admin-model-tiers.spec.ts", 10],
  ["briefing-settings.spec.ts", 10],
  ["skill-command.spec.ts", 10],
  ["simple-auth-card.spec.ts", 10],
  ["admin-task-knowledge.spec.ts", 10],
  ["connections-list.spec.ts", 10],
  ["workspace-files.spec.ts", 9],
  ["chat-attachment.spec.ts", 9],
  ["todo-recommend.spec.ts", 9],
  ["admin.spec.ts", 9],
  ["briefing-web-services.spec.ts", 9],
  ["generated-image.spec.ts", 9],
  ["execution-tree.spec.ts", 9],
  ["agent-tools.spec.ts", 9],
  ["saved-logins.spec.ts", 9],
  ["todo-screen.spec.ts", 9],
  ["chat.spec.ts", 9],
  ["appearance.spec.ts", 9],
  ["warm-chat-screen.spec.ts", 9],
  ["artifact.spec.ts", 9],
  ["follow-up-confirm-card.spec.ts", 8],
  ["admin-shared-instructions.spec.ts", 8],
  ["notification-list.spec.ts", 8],
  ["assistant-presence.spec.ts", 8],
  ["onboarding.spec.ts", 8],
  ["motion.spec.ts", 8],
  ["connector-onboarding.spec.ts", 8],
  ["sign-out.spec.ts", 7],
  ["page-frame.spec.ts", 7],
  ["todo-templates.spec.ts", 7],
  ["agent-avatar-specialist.spec.ts", 7],
  ["agent-team-delegation.spec.ts", 7],
  ["activity-scroll.spec.ts", 7],
  ["browser-card.spec.ts", 7],
  ["briefing-resume.spec.ts", 7],
  ["result-card.spec.ts", 7],
  ["approval-retry.spec.ts", 7],
  ["chat-document-attachment.spec.ts", 7],
  ["login-collapse.spec.ts", 7],
  ["message-list-follow.spec.ts", 7],
  ["check-result-message.spec.ts", 7],
  ["memory-document.spec.ts", 7],
  ["loading.spec.ts", 7],
  ["admin-added-models.spec.ts", 7],
  ["work-in-view.spec.ts", 7],
  ["usage-response-times.spec.ts", 6],
  ["stop.spec.ts", 6],
  ["model-category.spec.ts", 6],
  ["content-snapshot-save.spec.ts", 6],
  ["starters.spec.ts", 6],
  ["login-card-keep-input.spec.ts", 6],
  ["activity-group.spec.ts", 6],
  ["follow-up-start.spec.ts", 6],
  ["admin-eval-detail.spec.ts", 6],
  ["watch.spec.ts", 6],
  ["memory-use.spec.ts", 6],
  ["connection-explain.spec.ts", 6],
  ["chat-interim.spec.ts", 6],
  ["quiet-hours-settings.spec.ts", 6],
  ["chat-send-network-safety.spec.ts", 6],
  ["people-daily-quota.spec.ts", 6],
  ["card-width.spec.ts", 6],
  ["flow-progress.spec.ts", 6],
  ["composer-start-agent.spec.ts", 5],
  ["connector-examples.spec.ts", 5],
  ["agent-connections.spec.ts", 5],
  ["skill-delegation.spec.ts", 5],
  ["theme.spec.ts", 5],
  ["chat-outer-scroll.spec.ts", 5],
  ["proactive-check.spec.ts", 5],
  ["chat-attachment-gone.spec.ts", 5],
  ["assistant-presence-name-tags.spec.ts", 5],
]);

/**
 * 서버를 부르지 않아 `pnpm test:browser:pure` 가 따로 돌리는 spec 이다. CI 에서는 `browser-pure` job 이 돌리므로 shard 에 넣지 않는다.
 * 넣는 기준은 README 의 「서버 없는 spec」 이 갖는다.
 */
export const PURE_SPECS = [
  "account-card.spec.ts",
  "avatar-packs.spec.ts",
  "card-place.spec.ts",
  "message-list-card.spec.ts",
  "page-read-script.spec.ts",
  "payment-keypad.spec.ts",
  "login-form-script.spec.ts",
  "login-keep-dialog.spec.ts",
  "login-keep-script.spec.ts",
  "login-screen-script.spec.ts",
  "provider-targets.spec.ts",
  "request-box.spec.ts",
  "saved-accounts-card.spec.ts",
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
