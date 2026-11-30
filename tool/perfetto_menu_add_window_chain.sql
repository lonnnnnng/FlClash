-- 作者 long：只沿首次建窗onRemembered内的同步Binder flow追到system_server；加窗/焦点子切片是包容区间，不能相加。
-- 没有flow或addWindow标记时不推断AIDL方法，保留空结果；Running与等待分别记录，避免把10ms墙钟都记作App CPU。
WITH app_ui AS (
  SELECT t.utid FROM thread t JOIN process p USING(upid)
  WHERE p.name='com.lonnnnnng.flclash.performance' AND t.tid=p.pid
), remembered AS (
  SELECT s.* FROM slice s JOIN thread_track tt ON tt.id=s.track_id JOIN app_ui USING(utid)
  WHERE s.name='Compose:onRemembered' AND s.dur>0
), links AS (
  SELECT r.id remembered_id,b.id transaction_id,reply.id reply_id
  FROM remembered r JOIN slice b ON b.parent_id=r.id AND b.name='binder transaction'
  JOIN flow f ON f.slice_out=b.id JOIN slice reply ON reply.id=f.slice_in
  JOIN thread_track tt ON tt.id=reply.track_id JOIN thread t USING(utid) JOIN process p USING(upid)
  WHERE reply.name='binder reply' AND p.name='system_server' AND EXISTS (
    SELECT 1 FROM slice marker WHERE marker.track_id=reply.track_id
      AND marker.ts>=reply.ts AND marker.ts<=reply.ts+reply.dur AND marker.name GLOB 'wm.addWindow_*'
  )
), stages AS (
  SELECT remembered_id,'onRemembered' stage,remembered_id id FROM links
  UNION SELECT remembered_id,'app-binder',transaction_id FROM links
  UNION SELECT remembered_id,'system-reply',reply_id FROM links
  UNION SELECT l.remembered_id,'system-child',s.id FROM links l JOIN slice s ON s.parent_id=l.reply_id
  UNION SELECT l.remembered_id,'setView',s.id FROM links l JOIN slice r ON r.id=l.remembered_id
    JOIN slice s ON s.track_id=r.track_id AND s.ts>=r.ts AND s.ts<=r.ts+r.dur AND s.name LIKE 'VRI[%] setView%'
), intervals AS (
  SELECT stages.*,s.name,s.ts,s.dur,t.utid,t.name thread_name,p.name process_name
  FROM stages JOIN slice s USING(id) JOIN thread_track tt ON tt.id=s.track_id JOIN thread t USING(utid) JOIN process p USING(upid)
)
SELECT remembered_id,stage,id,process_name,thread_name,name,ts,round(dur/1e6,3) wall_ms,
  round((SELECT sum(max(0,min(st.ts+st.dur,i.ts+i.dur)-max(st.ts,i.ts))) FROM thread_state st
    WHERE st.utid=i.utid AND st.state='Running' AND st.ts<i.ts+i.dur AND st.ts+st.dur>i.ts)/1e6,3) running_ms,
  round((SELECT sum(max(0,min(st.ts+st.dur,i.ts+i.dur)-max(st.ts,i.ts))) FROM thread_state st
    WHERE st.utid=i.utid AND st.state IN ('S','I','D') AND st.ts<i.ts+i.dur AND st.ts+st.dur>i.ts)/1e6,3) waiting_ms
FROM intervals i ORDER BY ts,dur DESC;
