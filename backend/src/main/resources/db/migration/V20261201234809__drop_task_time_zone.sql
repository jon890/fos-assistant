-- 예약 작업은 서비스 시간대 하나로 해석한다. 작업마다 두던 시간대를 지운다(ADR-20261201 / service-timezone).
ALTER TABLE task DROP COLUMN time_zone;
