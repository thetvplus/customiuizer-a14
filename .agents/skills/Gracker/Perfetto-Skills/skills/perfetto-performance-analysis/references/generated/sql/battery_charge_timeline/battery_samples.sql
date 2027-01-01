-- GENERATED FILE - DO NOT EDIT.
-- Source: backend/skills/atomic/battery_charge_timeline.skill.yaml
-- Source SHA-256: c011a585bead066ad7063eb632ef3ae17928ffb5f7894e28bb82c5ebc2244bcb

SELECT
  ts,
  capacity_percent AS capacity_pct,
  charge_uah,
  energy_counter_uwh,
  voltage_uv,
  current_ua
FROM android_battery_charge
WHERE (${start_ts} IS NULL OR ts >= ${start_ts})
  AND (${end_ts} IS NULL OR ts < ${end_ts})
ORDER BY ts ASC
