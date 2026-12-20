-- KEYS[1] room:{r}:seq   KEYS[2] room:{r}:chat   KEYS[3] room:{r}:ended   KEYS[4] room:{r}:ratelimit:{u}
-- KEYS[5] room:{r}:dedup:{u}:{clientMsgId}   KEYS[6] room:{r}:paused (Redis 장애 복구 중 접수 정지, OPS-02)
-- ARGV: userId, nickname, text, clientMsgId, rateMax, rateWindowMillis, dedupTtlMillis, knownEnded('1' = DB가 ENDED)
-- returns {status, a, b}: OK/DUP -> seq, acceptedAt | RATE_LIMITED -> retryAfterSec, '' | ENDED, PAUSED -> '', ''
-- 접수 서비스는 항상 키 6개를 넘긴다. 키 3개로 부르는 다른 파트 테스트 도구는 도배 제한과 중복 확인 없이 접수한다

-- 이미 접수한 채팅의 재전송이면 종료 뒤라도 처음 결과를 돌려준다
if KEYS[5] then
	local previous = redis.call('GET', KEYS[5])
	if previous then
		local separator = string.find(previous, ':', 1, true)
		return {'DUP', string.sub(previous, 1, separator - 1), string.sub(previous, separator + 1)}
	end
end

-- ended 표시는 종료 7일 뒤 만료되므로 DB가 ENDED라고 알려 주면 그것으로도 막는다
if redis.call('EXISTS', KEYS[3]) == 1 or ARGV[8] == '1' then
	return {'ENDED', '', ''}
end

-- 복구 중에는 새 순번을 발급하지 않는다. 이미 접수한 재전송은 위에서 처음 결과를 돌려줬고, 도배 횟수도 쓰지 않는다
if KEYS[6] and redis.call('EXISTS', KEYS[6]) == 1 then
	return {'PAUSED', '', ''}
end

-- 고정 창: 창의 첫 채팅에서 만료를 걸고, 한도를 넘으면 창이 끝날 때까지 거절한다
if KEYS[4] then
	local sent = redis.call('INCR', KEYS[4])
	if sent == 1 then
		redis.call('PEXPIRE', KEYS[4], ARGV[6])
	end
	if sent > tonumber(ARGV[5]) then
		-- 남은 시간을 초로 내리면 안내한 시각에 다시 보내도 거절되므로 밀리초를 올림한다
		local remaining = redis.call('PTTL', KEYS[4])
		local seconds = remaining > 0 and math.floor((remaining + 999) / 1000) or 1
		return {'RATE_LIMITED', string.format('%d', seconds), ''}
	end
end

redis.call('INCR', KEYS[1])
local seq = redis.call('GET', KEYS[1])
local t = redis.call('TIME')
local acceptedAt = t[1] .. string.format('%06d', tonumber(t[2]))

redis.call('XADD', KEYS[2], '*',
	'seq', seq,
	'userId', ARGV[1],
	'nickname', ARGV[2],
	'text', ARGV[3],
	'clientMsgId', ARGV[4],
	'acceptedAt', acceptedAt)

if KEYS[5] then
	redis.call('SET', KEYS[5], seq .. ':' .. acceptedAt, 'PX', ARGV[7])
end

return {'OK', seq, acceptedAt}
