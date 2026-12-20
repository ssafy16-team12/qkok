-- 종료된 행사의 채팅 Stream 삭제(CHAT-10, SPEC 16.11).
-- KEYS[1] room:{r}:chat   KEYS[2] room:{r}:seq   KEYS[3] room:{r}:ended
-- ARGV[1] 종료 경계(chat_rooms.end_stream_id)  ARGV[2] Persister 커서  ARGV[3] Chat 서버 보관 여유 시간(ms)
-- ARGV[4] 분류기 Consumer Group  ARGV[5] 순번·종료 표시 만료(초)
-- returns {status}: NOT_ENDED | WAIT_END_FLAG | WAIT_PERSIST | WAIT_PERSIST_LOST | WAIT_CLASSIFIER | WAIT_BROADCAST
--   | DELETED | EXPIRED
-- 저장·분류가 종료 경계까지 끝나고 전파 여유 시간이 지난 뒤에만 지운다. 순번은 지우지 않고 종료 표시와 함께 만료시킨다.
-- Stream이 없어도 저장이 종료 경계에 못 미쳤으면(유실) 만료를 걸지 않고 기다린다.
local function parse(id)
	local ms, seq = string.match(id, '^(%d+)-(%d+)$')
	return tonumber(ms), tonumber(seq)
end
local function before(left, right)
	local lm, ls = parse(left)
	local rm, rs = parse(right)
	return lm < rm or (lm == rm and ls < rs)
end

local streamExists = redis.call('EXISTS', KEYS[1]) == 1
if redis.call('EXISTS', KEYS[3]) == 0 then
	-- DB는 종료인데 종료 표시가 없으면 지우지 않는다. 남은 Stream이 없으면 할 일이 없다.
	if streamExists then
		return {'WAIT_END_FLAG'}
	end
	return {'NOT_ENDED'}
end
if ARGV[1] ~= '0-0' and before(ARGV[2], ARGV[1]) then
	if streamExists then
		return {'WAIT_PERSIST'}
	end
	return {'WAIT_PERSIST_LOST'}
end
local status = 'EXPIRED'
if streamExists then
	if ARGV[1] ~= '0-0' then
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
			if name == ARGV[4] then
				delivered = last
			end
		end
		if not delivered or before(delivered, ARGV[1]) then
			return {'WAIT_CLASSIFIER'}
		end
		if tonumber(redis.call('XPENDING', KEYS[1], ARGV[4])[1]) > 0 then
			return {'WAIT_CLASSIFIER'}
		end
		local now = redis.call('TIME')
		local nowMs = tonumber(now[1]) * 1000 + math.floor(tonumber(now[2]) / 1000)
		if nowMs - parse(ARGV[1]) < tonumber(ARGV[3]) then
			return {'WAIT_BROADCAST'}
		end
	end
	redis.call('DEL', KEYS[1])
	status = 'DELETED'
end
-- 이미 만료가 걸려 있으면 늘리지 않는다.
for i = 2, 3 do
	if redis.call('TTL', KEYS[i]) == -1 then
		redis.call('EXPIRE', KEYS[i], ARGV[5])
	end
end
return {status}
