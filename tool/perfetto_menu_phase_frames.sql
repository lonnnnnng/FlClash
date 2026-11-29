-- 作者 long：首开与暖开分别保留每轮窗口，关闭也按所属轮次统计，不能把多次开合合计掩盖首次建窗。
-- FrameTimeline以layer frame id去重；一个frame可以同时属于多个jank类别，分类计数不能相加。
WITH phases AS (
  SELECT id, ts, dur, name,
         ROW_NUMBER() OVER (PARTITION BY name ORDER BY ts) AS cycle
  FROM slice
  WHERE name IN ('kclash/menu/open-window', 'kclash/menu/close-window') AND dur > 0
), frames AS (
  SELECT f.*
  FROM actual_frame_timeline_slice f JOIN process p USING (upid)
  WHERE p.name = 'com.lonnnnnng.flclash.performance'
    AND f.layer_name GLOB '*弹出式窗口*'
), roots AS (
  SELECT s.id, s.ts, s.dur
  FROM slice s JOIN thread_track tt ON tt.id = s.track_id
  JOIN thread t USING (utid) JOIN process p USING (upid)
  WHERE p.name = 'com.lonnnnnng.flclash.performance' AND t.tid = p.pid
    AND s.name GLOB 'Choreographer#doFrame [0-9]*' AND s.dur > 0
)
SELECT p.id phase_id, p.name, p.cycle,
       CASE WHEN p.name = 'kclash/menu/close-window' THEN 'close'
            WHEN p.cycle = 1 THEN 'first-open' ELSE 'warm-open' END AS kind,
       p.ts, p.dur,
       COUNT(DISTINCT f.id) AS frame_rows,
       COUNT(DISTINCT CASE WHEN f.jank_type LIKE '%App Deadline Missed%' THEN f.id END) AS app_deadline_missed,
       COUNT(DISTINCT CASE WHEN f.jank_type LIKE '%Dropped Frame%' THEN f.id END) AS dropped_frame,
       COUNT(DISTINCT CASE WHEN f.jank_type LIKE '%Buffer Stuffing%' THEN f.id END) AS buffer_stuffing,
       COUNT(DISTINCT CASE WHEN f.latched_fence_state IS NOT NULL THEN f.id END) AS populated_fence_state,
       ROUND((SELECT MAX(r.dur) FROM roots r WHERE r.ts >= p.ts AND r.ts < p.ts + p.dur) / 1e6, 3) AS max_ui_frame_wall_ms,
       ROUND((SELECT r.dur FROM roots r WHERE r.ts >= p.ts AND r.ts < p.ts + p.dur ORDER BY r.ts LIMIT 1) / 1e6, 3) AS first_ui_frame_wall_ms
FROM phases p LEFT JOIN frames f ON f.ts >= p.ts AND f.ts < p.ts + p.dur
GROUP BY p.id ORDER BY p.ts;
