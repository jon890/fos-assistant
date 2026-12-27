import { z } from "zod";

export const INTERVIEW_SOURCE_ADAPTERS = [
  "feed",
  "page",
  "youtube",
  "static",
] as const;
export const INTERVIEW_SOURCE_CLASSES = [
  "official-reference",
  "engineering-practice",
  "conference-talk",
  "open-source-guide",
] as const;
export const INTERVIEW_SOURCE_USAGES = [
  "answer-authority",
  "scenario-discovery",
  "coverage-map",
] as const;
export const INTERVIEW_TOPICS = [
  "java-spring",
  "database",
  "cs",
  "operations",
  "system-design",
  "ai-platform",
  "behavioral",
] as const;

/** 공개 DNS 에 없는 이름이다. 점이 없는 이름(`localhost`, 사내 이름)은 따로 거른다. */
const INTERNAL_SUFFIX =
  /\.(?:localhost|local|localdomain|internal|intranet|private|corp|home|lan|arpa)$/;
/** 로그인 값을 싣는 질의 이름이다. `access_token`, `api-key` 처럼 붙은 이름도 잡는다. */
const CREDENTIAL_PARAMETER =
  /(?:token|secret|password|passwd|pwd|api[-_]?key|access[-_]?key|auth|credential|signature|session(?:[-_]?id)?)$|^(?:sig|sid|jwt)$/i;

function hasCredentialParameter(text: string): boolean {
  return [...new URLSearchParams(text).keys()].some((name) =>
    CREDENTIAL_PARAMETER.test(name),
  );
}

/**
 * 누구나 로그인 없이 여는 https 주소인지 본다. IP 를 바로 적은 주소는 공개 대역이어도 받지 않는다.
 * 이름만 보고 DNS 는 묻지 않는다.
 */
export function isPublicHttpsUrl(value: string): boolean {
  if (!URL.canParse(value)) return false;
  const url = new URL(value);
  // URL 이 `2130706433` 이나 `0x7f.1` 같은 표기도 점 네 칸의 IPv4 로 바꿔 준다.
  const host = url.hostname.replace(/\.$/, "");
  return (
    url.protocol === "https:" &&
    !url.username &&
    !url.password &&
    host.includes(".") &&
    !host.startsWith("[") &&
    !/^\d+(?:\.\d+){3}$/.test(host) &&
    !INTERNAL_SUFFIX.test(host) &&
    !hasCredentialParameter(url.search) &&
    !hasCredentialParameter(url.hash.slice(1))
  );
}

/**
 * YouTube 채널 첫 화면 주소로 고친다. 채널 주소가 아니면 `null` 이다.
 * 수집은 저장한 경로 뒤에 `/videos` 를 붙여 열므로 뒤에 붙은 탭 이름과 질의를 뗀다.
 */
function youTubeChannelUrl(value: string): string | null {
  if (!URL.canParse(value)) return null;
  const { hostname, pathname } = new URL(value);
  if (!/(?:^|\.)youtube\.com$/.test(hostname)) return null;
  const channel = /^\/(?:@[^/]+|(?:channel|c|user)\/[^/]+)(?=\/|$)/.exec(
    // URL 은 복사한 주소의 `%40` 을 `@` 로 풀지 않는다.
    pathname.replace(/^\/%40/, "/@"),
  );
  return channel && `https://www.youtube.com${channel[0]}`;
}

// 거절한 주소에는 로그인 값이 있을 수 있어 문구에 값을 싣지 않는다.
const publicHttpsUrl = z.string().refine(isPublicHttpsUrl, {
  message:
    "https 공개 주소만 받습니다. 내부 주소, IP 주소, 로그인 정보가 든 주소는 등록할 수 없습니다.",
});
const nonEmpty = z.string().trim().min(1);

export const interviewSourceKeySchema = nonEmpty
  .max(100)
  .regex(
    /^[a-z0-9]+(?:-[a-z0-9]+)*$/,
    "key는 영문 소문자와 숫자를 - 로 이어 적습니다.",
  );
export const interviewSourceNoteSchema = nonEmpty.max(500);

export const interviewSourceAddSchema = z
  .object({
    sourceKey: interviewSourceKeySchema,
    title: nonEmpty.max(255),
    sourceClass: z.enum(INTERVIEW_SOURCE_CLASSES),
    usages: z.array(z.enum(INTERVIEW_SOURCE_USAGES)).min(1),
    topics: z.array(z.enum(INTERVIEW_TOPICS)).min(1),
    url: publicHttpsUrl,
    feedUrl: publicHttpsUrl.nullable(),
    adapter: z.enum(INTERVIEW_SOURCE_ADAPTERS),
    note: interviewSourceNoteSchema,
  })
  .strict()
  .superRefine((source, context) => {
    if (source.adapter === "feed" && !source.feedUrl) {
      context.addIssue({
        code: "custom",
        path: ["feedUrl"],
        message: "feed 어댑터에는 feedUrl이 필요합니다.",
      });
    }
    if (source.adapter === "youtube" && !youTubeChannelUrl(source.url)) {
      context.addIssue({
        code: "custom",
        path: ["url"],
        message:
          "youtube 어댑터에는 YouTube 채널 첫 화면 주소(/@이름, /channel/<id>, /c/<이름>, /user/<이름>)가 필요합니다. 재생목록이나 동영상 하나의 주소에서는 후보를 모을 수 없습니다.",
      });
    }
    if (
      source.usages.includes("answer-authority") &&
      source.sourceClass !== "official-reference"
    ) {
      context.addIssue({
        code: "custom",
        path: ["usages"],
        message: "답변의 정답 근거는 official-reference만 맡을 수 있습니다.",
      });
    }
    if (
      source.sourceClass === "open-source-guide" &&
      source.adapter !== "static"
    ) {
      context.addIssue({
        code: "custom",
        path: ["adapter"],
        message: "오픈소스 면접 가이드는 static 어댑터로만 등록합니다.",
      });
    }
  })
  .transform((source) =>
    source.adapter === "youtube"
      ? { ...source, url: youTubeChannelUrl(source.url) ?? source.url }
      : source,
  );

export type InterviewSource = Omit<
  z.infer<typeof interviewSourceAddSchema>,
  "note"
> & {
  enabled: boolean;
  /** 추가하거나 끄고 켠 까닭. 기본 출처는 바꾸기 전까지 비어 있다. */
  note: string | null;
};
