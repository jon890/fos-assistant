import type { CareerDatabase } from "../database.ts";
import { todaySeoulIsoDate } from "./seoul-date.ts";
import { inWriteTransaction } from "./client.ts";
import { ExclusionRepository } from "./exclusion-repository.ts";
import type { ExclusionsRequest, PositionExclusion } from "./schema.ts";

/** 개인 공고 제외 규칙을 다룬다. */
export class ExclusionService {
  private readonly exclusions = new ExclusionRepository();

  constructor(private readonly db: CareerDatabase) {}

  /**
   * 아직 유효한 개인 공고 제외 규칙을 준다.
   *
   * 판정 기준 날짜는 Seoul 기준이다. `expiresAt` 이 오늘이면 아직 적용하고 다음 날부터 뺀다.
   */
  async listExclusions(now = new Date()): Promise<PositionExclusion[]> {
    return this.exclusions.listExclusions(todaySeoulIsoDate(now), this.db);
  }

  /**
   * 제외 규칙 전체를 받은 배열로 바꾼다.
   *
   * 규칙 하나를 고치는 경로를 두지 않는다. 사람이 한 번에 검토하는 단위가 목록 전체다.
   * 대체와 되읽기를 한 transaction 에서 해, 돌려준 목록이 방금 쓴 것과 어긋나지 않게 한다.
   */
  async replaceExclusions(
    request: ExclusionsRequest,
    now = new Date(),
  ): Promise<PositionExclusion[]> {
    const today = todaySeoulIsoDate(now);
    return inWriteTransaction(this.db, async (tx) => {
      await this.exclusions.lockExclusions(tx);
      await this.exclusions.replaceExclusions(request.exclusions, tx);
      return this.exclusions.listExclusions(today, tx);
    });
  }
}
