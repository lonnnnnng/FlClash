-- 作者 long：open-window在LaunchedEffect才开始，首次组合/测量可能发生在前一帧；按实际Popup组合切片归属建窗根帧。
-- 只选上次close结束到本次open开始之间的首个popup-content-compose；未观测到则留空，不凭最近长帧猜测。
WITH ui AS (
  SELECT t.utid, t.tid, p.pid FROM thread t JOIN process p USING (upid)
  WHERE p.name = 'com.lonnnnnng.flclash.performance' AND t.tid = p.pid
), marks AS (
  SELECT s.* FROM slice s WHERE name = 'kclash/menu/open-window' AND dur > 0
), openings AS (
  SELECT m.*, ROW_NUMBER() OVER (ORDER BY ts) cycle,
    coalesce((SELECT max(c.ts + c.dur) FROM slice c
      WHERE c.name = 'kclash/menu/close-window' AND c.dur > 0 AND c.ts < m.ts), 0) lower_bound
  FROM marks m
), roots AS (
  SELECT s.*, t.utid FROM slice s JOIN thread_track t ON t.id = s.track_id JOIN ui USING (utid)
  WHERE s.name GLOB 'Choreographer#doFrame [0-9]*' AND s.dur > 0
), matched AS (
  SELECT o.id open_id, o.cycle, o.ts marker_ts,
    (SELECT s.id FROM slice s JOIN thread_track tt ON tt.id = s.track_id JOIN ui USING (utid)
     WHERE s.name = 'kclash/menu/popup-content-compose' AND s.ts >= o.lower_bound AND s.ts <= o.ts
     ORDER BY s.ts LIMIT 1) compose_id
  FROM openings o
)
SELECT m.cycle, m.open_id, m.compose_id, r.id frame_id, r.ts, r.dur,
  round(r.dur / 1e6, 3) wall_ms,
  round((SELECT sum(max(0, min(st.ts + st.dur, r.ts + r.dur) - max(st.ts, r.ts)))
    FROM thread_state st WHERE st.utid = r.utid AND st.state = 'Running'
      AND st.ts < r.ts + r.dur AND st.ts + st.dur > r.ts) / 1e6, 3) running_ms,
  round((m.marker_ts - (r.ts + r.dur)) / 1e6, 3) marker_after_frame_ms,
  round((SELECT sum(s.dur) FROM slice s WHERE s.track_id = r.track_id
    AND s.name = 'kclash/popup-root/measure' AND s.ts >= r.ts AND s.ts + s.dur <= r.ts + r.dur) / 1e6, 3) popup_measure_ms,
  round(c.dur / 1e6, 3) popup_compose_ms
FROM matched m LEFT JOIN slice c ON c.id = m.compose_id
LEFT JOIN roots r ON r.track_id = c.track_id AND r.ts <= c.ts AND r.ts + r.dur >= c.ts + c.dur
ORDER BY m.cycle;
