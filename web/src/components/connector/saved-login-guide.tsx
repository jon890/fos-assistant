"use client";

import { Markdown } from "@fos/shared/components/chat/markdown.tsx";
import type { SavedLoginGuide as Guide } from "@/lib/saved-logins";

/**
 * 저장한 로그인 줄을 펼쳤을 때 맨 위에 보이는 설명이다(connection-guide design 「화면」).
 * 「할 수 있는 일」, 「알아 둘 점」, 「안전하게 지키는 방법」 의 차례로 두고, 알아 둘 점이 없으면 그 절을 그리지 않는다.
 * 작업 지식 이름이 있는 글만 관리자가 쓴 Markdown 으로 그리고(rule-55), 공통 글과 알아 둘 점, 안전 줄은 글자 그대로 둔다.
 */
export function SavedLoginGuide({ guide }: { guide: Guide }) {
  return (
    <div data-testid="saved-login-guide" className="space-y-3 text-sm">
      <section aria-label="할 수 있는 일" className="space-y-1">
        <h3 className="font-semibold">할 수 있는 일</h3>
        <ul className="space-y-2">
          {guide.abilities.map((ability, index) => (
            <li
              key={`${ability.name ?? ""}-${index}`}
              data-testid="saved-login-ability"
            >
              {ability.name ? (
                <>
                  <p className="font-medium">{ability.name}</p>
                  <Markdown density="compact">{ability.text}</Markdown>
                </>
              ) : (
                <p>{ability.text}</p>
              )}
            </li>
          ))}
        </ul>
      </section>
      {guide.notices.length > 0 ? (
        <section aria-label="알아 둘 점" className="space-y-1">
          <h3 className="font-semibold">알아 둘 점</h3>
          <ul className="list-disc space-y-0.5 pl-5">
            {guide.notices.map((notice) => (
              <li key={notice}>{notice}</li>
            ))}
          </ul>
        </section>
      ) : null}
      <section aria-label="안전하게 지키는 방법" className="space-y-1">
        <h3 className="font-semibold">안전하게 지키는 방법</h3>
        <ul className="list-disc space-y-0.5 pl-5">
          {guide.safety.map((line) => (
            <li key={line.id} data-safety-id={line.id}>
              {line.text}
            </li>
          ))}
        </ul>
      </section>
    </div>
  );
}
