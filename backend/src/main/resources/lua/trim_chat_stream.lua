-- 진행 중 행사의 채팅 Stream 정리(CHAT-10, SPEC 16.11).
-- KEYS[1] room:{r}:chat
-- ARGV[1] Persister 커서(room_cursor.last_stream_id)  ARGV[2] Chat 서버 보관 여유 시간(ms)  ARGV[3] 분류기 Consumer Group
-- returns {status, safe, removed}: NONE | NO_GROUP | TRIMMED
-- 저장·분류·전파 가운데 가장 뒤처진 위치보다 오래된 채팅만 지운다(XTRIM MINID는 safe 이상을 남긴다).
local function parse(id)
	local ms, seq = string.match(id, '^(%d+)-(%d+)$')
	return tonumber(ms), tonumber(seq)
end
local function before(left, right)
	local lm, ls = parse(left)
	local rm, rs = parse(right)
	return lm < rm or (lm == rm and ls < rs)
end

if redis.call('EXISTS', KEYS[1]) == 0 then
	return {'NONE', '', 0}
end
local delivered
for _, group in ipairs(redis.call('XINFO', 'GROUPS', KEYS[1])) do
	local name, last
	for i = 1, #group, 2 do
		if group[i] == 'name' then
			name = group[i + 1]
		elseif group[i] == 'last-delivered-id' then
			last = group[i + 1]
		end
	end
	if name == ARGV[3] then
		delivered = last
	end
end
-- 분류기가 아직 그룹을 만들지 않았으면 처음부터 읽을 수 있으므로 지우지 않는다.
if not delivered then
	return {'NO_GROUP', '', 0}
end
local safe = ARGV[1]
if before(delivered, safe) then
	safe = delivered
end
local pending = redis.call('XPENDING', KEYS[1], ARGV[3])
if tonumber(pending[1]) > 0 and before(pending[2], safe) then
	safe = pending[2]
end
-- Chat 서버는 읽기 위치를 노드 메모리에만 두므로, 접수 시각(Stream ID의 ms) 기준 여유 시간 안의 채팅은 남긴다.
local now = redis.call('TIME')
local retained = string.format('%d-0', tonumber(now[1]) * 1000 + math.floor(tonumber(now[2]) / 1000)
	- tonumber(ARGV[2]))
if before(retained, safe) then
	safe = retained
end
local removed = redis.call('XTRIM', KEYS[1], 'MINID', safe)
return {'TRIMMED', safe, removed}
