"use client";

import { cn } from "cn";
import { UserRound } from "lucide-react";
import { useEffect, useState } from "react";
import { Button } from "@/components/ui/button";
import { useOnboarding } from "./onboarding-provider";

/**
 * 대화 화면 위의 「프로필 채우기 이어 하기」 띠다(스펙 REQ2, DECISION16). 온보딩을 끝내지 않았고 이번 접속에 창을 띄우지 않았을 때
 * 보이고, 누르면 남은 단계부터 창을 연다. 모든 단계를 끝내거나 건너뛰면 사라진다. 화면 고정 문구라 호칭을 넣지 않는다(스펙 DECISION8).
 *
 * <p>띠는 접속 응답 뒤에 생긴다. 대화가 한 번에 띠 높이만큼 밀리지 않게 높이를 0 에서 펼친다(rule-69).
 */
export function OnboardingBanner() {
  const { banner, resume } = useOnboarding();
  const [expanded, setExpanded] = useState(false);

  useEffect(() => {
    if (!banner) return;
    // 접힌 첫 그림을 그린 다음 프레임에 펼쳐야 높이 전환이 일어난다.
    const frame = requestAnimationFrame(() => setExpanded(true));
    return () => {
      cancelAnimationFrame(frame);
      setExpanded(false);
    };
  }, [banner]);

  if (!banner) return null;
  return (
    <div
      className={cn(
        "grid shrink-0 transition-[grid-template-rows] duration-base ease-out",
        expanded ? "grid-rows-[1fr]" : "grid-rows-[0fr]",
      )}
    >
      <div
        role="region"
        aria-label="프로필 채우기"
        className="min-h-0 overflow-hidden"
      >
        <div className="flex items-center justify-between gap-3 border-b border-border bg-primary-soft px-4 py-2 text-sm">
          <p className="min-w-0 text-foreground">
            프로필을 채우면 비서가 나를 더 잘 알아요.
          </p>
          <Button size="sm" variant="outline" onClick={resume}>
            <UserRound />
            프로필 채우기 이어 하기
          </Button>
        </div>
      </div>
    </div>
  );
}
