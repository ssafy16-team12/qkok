-- KEYS[1] room:{r}:chat   KEYS[2] room:{r}:ended
-- 접수 스크립트가 사이에 실행될 수 없다. 조회가 실패하면 차단 표시도 쓰지 않는다.
local boundary = '0-0'
if redis.call('EXISTS', KEYS[1]) == 1 then
    -- 모든 메시지가 trim된 Stream도 마지막으로 발급한 ID를 보존한다.
    local info = redis.call('XINFO', 'STREAM', KEYS[1])
    boundary = nil
    for i = 1, #info, 2 do
        if info[i] == 'last-generated-id' then
            boundary = info[i + 1]
            break
        end
    end
    if not boundary then
        return redis.error_reply('Missing stream boundary')
    end
end
-- DB 재시도 중에도 유지한다. 정리 워커가 소비 완료를 확인한 후에만 만료시킨다.
redis.call('SET', KEYS[2], '1', 'NX')
return boundary
