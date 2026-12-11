import { z } from "zod";
import {
  CareerError,
  logToolFailure,
  safeError,
  type CareerErrorCode,
} from "./errors.ts";
import type { GithubProfileRepo } from "./github.ts";
import { withToolDescriptions } from "./tool-metadata.ts";
import {
  getWantedResumeSchema,
  updateWantedResumeSchema,
  type GetWantedResumeArgs,
  type UpdateWantedResumeArgs,
} from "./wanted/fields.ts";
import { WantedTools } from "./wanted/tools.ts";

const maxBodyBytes = 65_536;
const nonBlankWithinLimit = z
  .string()
  .refine((value) => value.trim().length > 0)
  .refine((value) => new TextEncoder().encode(value).length <= maxBodyBytes);

type UpdateGithubProfileArgs = {
  readme: string;
  chart?: string;
  expectedBranch: string;
  expectedHead: string;
};

// 노트북의 사용량 묶음이 만든 월별 차트. SVG 한 문서만 받는다. 숫자와 배지는 README 안에 있으므로 따로 받지 않는다.
const usageChart = nonBlankWithinLimit.refine(
  (value) => /^<svg[\s>]/.test(value) && /<\/svg>\s*$/.test(value),
);

// README 와, 있으면 사용량 차트(agent-usage.svg)를 받는다. strictObject 로 months 같은 그 밖의 키를 거절한다.
const updateGithubProfileSchema = z.strictObject({
  readme: nonBlankWithinLimit,
  chart: usageChart.optional(),
  // get_github_profile 이 돌려준 branch 와 head 다. 저장된 승인 인자에 함께 들어 있어서
  // 나중에 실행한 승인도 사용자가 검토한 시점을 가리킨다.
  expectedBranch: z.string().min(1).max(255),
  expectedHead: z.string().regex(/^[0-9a-f]{40}$/),
});

// 여기 도구는 모두 바깥 사이트(GitHub, 원티드)에 닿는다. 커리어 자료는 이 서버가 닿지 않는 에이전트 작업 폴더에 있어서
// 그 작업은 스킬과 로컬 실행기가 맡는다.
export const toolDefinitions: Record<
  string,
  { description: string; schema: z.ZodType }
> = withToolDescriptions({
  check_connection: {
    schema: z.strictObject({}),
  },
  get_github_profile: {
    schema: z.strictObject({}),
  },
  update_github_profile: {
    schema: updateGithubProfileSchema,
  },
  get_wanted_resume: {
    schema: getWantedResumeSchema,
  },
  update_wanted_resume: {
    schema: updateWantedResumeSchema,
  },
});

// 연결 칸을 다시 넣거나 단추로 다시 연결하면 풀리는 코드다.
const CONNECTION_CODES = new Set<CareerErrorCode>([
  "CAREER_GITHUB_NOT_CONFIGURED",
  "CAREER_GITHUB_UNAUTHORIZED",
]);

/** 연결 칸이 비어 멈춘 넘기기다. 탭이 없다. 모델이 성공으로 읽지 않고 token 을 대화로 받지 않게 안내한다. */
function connectionHandoff(code: CareerErrorCode) {
  return {
    status: "HUMAN_ACTION_REQUIRED",
    message:
      "GitHub 연결이 필요합니다. 끝나지 않았고 결과가 없습니다. 대화에 뜬 GitHub 연결 카드에서 사용자가 연결을 마칠 때까지 다시 부르지 마세요. token 을 대화에 써 달라고 하지 마세요.",
    handoff: { code, need: "connection" },
  };
}

type ToolResult = {
  content: [{ type: "text"; text: string }];
  isError?: true;
  structuredContent?: Record<string, unknown>;
};

export class CareerTools {
  constructor(
    private readonly github?: GithubProfileRepo,
    // 중계 주소가 없으면 두 원티드 도구가 CAREER_BROWSER_UNREACHABLE 로 답한다.
    private readonly wanted: WantedTools = new WantedTools(undefined),
  ) {}

  async call(name: string, raw: unknown): Promise<ToolResult> {
    try {
      if (!Object.hasOwn(toolDefinitions, name))
        throw new CareerError("CAREER_UNKNOWN_TOOL");
      const parsed = toolDefinitions[name]!.schema.safeParse(raw);
      if (!parsed.success) throw new CareerError("CAREER_INVALID_INPUT");
      switch (name) {
        case "check_connection": {
          // GitHub 은 선택이라 토큰이 없어도 연결은 정상이다.
          await this.github?.check();
          const result = { github: this.github ? "ok" : "not_configured" };
          return { ...this.success(result), structuredContent: result };
        }
        case "get_github_profile":
          return await this.readGithub();
        case "update_github_profile": {
          const { readme, chart, expectedBranch, expectedHead } =
            parsed.data as UpdateGithubProfileArgs;
          const message =
            chart === undefined
              ? "docs: 프로필 README 를 갱신한다"
              : "docs: 프로필 README 와 사용량 차트를 갱신한다";
          return this.success(
            await this.requireGithub().commitProfile(
              readme,
              message,
              { branch: expectedBranch, head: expectedHead },
              chart,
            ),
          );
        }
        // 화면 넘기기와 멈춘 실행은 isError 가 아닌 정상 결과다(ADR-20261111 / connector-handoff, ADR-092).
        case "get_wanted_resume":
          return this.success(
            await this.wanted.getResume(parsed.data as GetWantedResumeArgs),
          );
        case "update_wanted_resume":
          return this.success(
            await this.wanted.updateResume(
              parsed.data as UpdateWantedResumeArgs,
            ),
          );
      }
      throw new CareerError("CAREER_UNKNOWN_TOOL");
    } catch (error) {
      logToolFailure(name, error);
      const extra = error instanceof CareerError ? (error.details ?? {}) : {};
      return {
        isError: true,
        content: [
          {
            type: "text",
            text: JSON.stringify({ error: safeError(error), ...extra }),
          },
        ],
      };
    }
  }

  /**
   * 연결 칸이 비었거나 token 이 거절되면 오류 대신 대화의 연결 카드를 띄울 넘기기를 낸다(fos-assistant ADR-20261111 / connector-handoff 의
   * `connection`). 갱신은 이 읽기가 준 head 가 있어야 해서, 읽기에서 먼저 걸린다. 승인을 거쳐 Control Plane 이 실행하는 갱신은 결과가 fos-ctx 를
   * 지나지 않으므로 지금처럼 오류로 둔다.
   */
  private async readGithub(): Promise<ToolResult> {
    try {
      return this.success(await this.requireGithub().read());
    } catch (error) {
      if (!(error instanceof CareerError) || !CONNECTION_CODES.has(error.code))
        throw error;
      logToolFailure("get_github_profile", error);
      return this.success(connectionHandoff(error.code));
    }
  }

  private requireGithub(): GithubProfileRepo {
    if (!this.github) throw new CareerError("CAREER_GITHUB_NOT_CONFIGURED");
    return this.github;
  }

  private success(value: unknown): ToolResult {
    return { content: [{ type: "text", text: JSON.stringify(value) }] };
  }
}
