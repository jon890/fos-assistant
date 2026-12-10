/** 서버가 알림 줄 끝에 붙이는 링크다. 줄 글과 링크를 나눠 링크는 단추로 그린다. 서버의 같은 글과 맞춘다. */
const SUFFIX_LINKS = [
  // 사용자가 비서의 브라우저 사용을 꺼 둔 줄이다. 옛 줄은 없어진 「내 브라우저」 화면을 가리켜 같은 칸으로 보낸다(handoff-screen 설계 DECISION8)
  {
    suffix: " [브라우저 설정](/connections#browser)",
    href: "/connections#browser",
    label: "브라우저 설정",
  },
  {
    suffix: " [내 브라우저 설정](/browser)",
    href: "/connections#browser",
    label: "브라우저 설정",
  },
  // 개인 지식 처음 채우기가 남기는 줄이다(docs/features/proactive/personal-knowledge/design.md 의 「처음 채우기(PR1)」)
  {
    suffix: " [검토할 기억 열기](/memory)",
    href: "/memory",
    label: "검토할 기억 열기",
  },
] as const;

export type SystemLineLink = { text: string; href: string; label: string };

/** 알림 줄 끝의 링크를 읽는다. 아는 끝맺음이 아니면 `null` 이다. */
export function systemLineLink(content: string): SystemLineLink | null {
  for (const link of SUFFIX_LINKS) {
    if (content.endsWith(link.suffix)) {
      return {
        text: content.slice(0, -link.suffix.length),
        href: link.href,
        label: link.label,
      };
    }
  }
  return null;
}
