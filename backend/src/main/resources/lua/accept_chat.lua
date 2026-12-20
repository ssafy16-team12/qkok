-- KEYS[1] room:{r}:seq   KEYS[2] room:{r}:chat   KEYS[3] room:{r}:ended   KEYS[4] room:{r}:ratelimit:{u}
-- ARGV: userId, nickname, text, clientMsgId, rateMax, rateWindowMillis
-- returns {status, a, b}: OK -> seq, acceptedAt | RATE_LIMITED -> retryAfterSec, '' | ENDED -> '', ''
if redis.call('EXISTS', KEYS[3]) == 1 then
	return {'ENDED', '', ''}
end

-- 고정 창: 창의 첫 채팅에서 만료를 걸고, 한도를 넘으면 창이 끝날 때까지 거절한다.
-- 접수 서비스는 항상 KEYS[4]를 넘긴다. 키 3개로 부르는 다른 파트 테스트 도구는 제한 없이 접수한다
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

return {'OK', seq, acceptedAt}
