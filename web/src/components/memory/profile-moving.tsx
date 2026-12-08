import Link from "next/link";
import { Badge } from "@/components/ui/badge";
import {
  profileConfirmHref,
  profileMovingMarks,
  type ProfileMoving,
} from "@/lib/user-profile";

/**
 * 사용자 프로필로 옮기는 중인 기억의 표시다(docs/features/memory/user-profile/design.md 의 「기억 화면 표시(PR2 서버, PR3 화면)」).
 * 칸이 정해진 표시는 「내 프로필」 의 그 칸 확인으로 가는 링크다. 줄의 펼치기 단추 안에는 링크를 둘 수 없어 단추 밖 제목 아래에 그린다.
 */
export function ProfileMovingMarks({
  moving,
}: {
  moving: ProfileMoving | null | undefined;
}) {
  const marks = profileMovingMarks(moving);
  if (marks.length === 0) return null;
  return (
    <div
      className="flex flex-wrap gap-2 px-4 pb-3"
      data-testid="memory-profile-moving"
    >
      {marks.map((mark) =>
        mark.field ? (
          <Link
            key={mark.text}
            href={profileConfirmHref(mark.field)}
            prefetch={false}
            className="rounded-full outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
          >
            <Badge variant="outline" className="hover:bg-accent">
              {mark.text}
            </Badge>
          </Link>
        ) : (
          <Badge key={mark.text} variant="outline">
            {mark.text}
          </Badge>
        ),
      )}
    </div>
  );
}
