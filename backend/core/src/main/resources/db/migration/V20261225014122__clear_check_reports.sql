-- 살펴보기 보고를 사용자 데이터 key 로 봉인하면서 평문으로 저장된 지난 보고를 비운다. 옛 보고를 새 형식으로 옮기지 않는다.
-- 비운 보고가 담던 「이미 알린 것」 도 함께 사라져, 배포 직후 한 번은 이미 알린 소식을 다시 알릴 수 있다.
UPDATE proactive_check SET report_json = NULL WHERE report_json IS NOT NULL;
