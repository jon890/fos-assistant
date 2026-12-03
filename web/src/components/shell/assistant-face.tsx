import { cn } from "cn";

/**
 * 비서의 얼굴 표시다. 살구빛 동그라미에 눈과 웃는 입을 선으로 그린다(warm-companion 스펙 DECISION23).
 *
 * <p>이모지는 기기마다 모양이 달라 쓰지 않는다. 앱 이름 옆 꾸밈이라 낭독기에는 읽히지 않는다.
 * 비서 캐릭터로 바꿀 때는 이 부품만 고친다.
 */
export function AssistantFace({ className }: { className?: string }) {
  return (
    <span
      data-testid="assistant-face"
      aria-hidden="true"
      className={cn(
        "flex size-7 shrink-0 items-center justify-center rounded-full bg-primary-soft text-primary",
        className,
      )}
    >
      <svg
        viewBox="0 0 24 24"
        className="size-5"
        fill="none"
        stroke="currentColor"
        strokeWidth="2"
        strokeLinecap="round"
      >
        <path d="M8.5 10v1" />
        <path d="M15.5 10v1" />
        <path d="M8 14.5c1 1.4 2.4 2 4 2s3-.6 4-2" />
      </svg>
    </span>
  );
}
