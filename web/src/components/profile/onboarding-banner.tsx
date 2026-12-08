"use client";

import { UserRound } from "lucide-react";
import { Button } from "@/components/ui/button";
import { useOnboarding } from "./onboarding-provider";

/**
 * 대화 화면 위의 「프로필 채우기 이어 하기」 띠다(스펙 REQ2, DECISION16). 온보딩을 끝내지 않았고 이번 접속에 창을 띄우지 않았을 때
 * 보이고, 누르면 남은 단계부터 창을 연다. 모든 단계를 끝내거나 건너뛰면 사라진다. 화면 고정 문구라 호칭을 넣지 않는다(스펙 DECISION8).
 */
export function OnboardingBanner() {
  const { banner, resume } = useOnboarding();
  if (!banner) return null;
  return (
    <div
      role="region"
      aria-label="프로필 채우기"
      className="flex shrink-0 items-center justify-between gap-3 border-b border-border bg-primary-soft px-4 py-2 text-sm"
    >
      <p className="min-w-0 text-foreground">
        프로필을 채우면 비서가 나를 더 잘 알아요.
      </p>
      <Button size="sm" variant="outline" onClick={resume}>
        <UserRound />
        프로필 채우기 이어 하기
      </Button>
    </div>
  );
}
