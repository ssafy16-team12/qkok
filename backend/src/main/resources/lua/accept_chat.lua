-- KEYS[1] room:{r}:seq   KEYS[2] room:{r}:chat   KEYS[3] room:{r}:ended
-- ARGV: userId, nickname, text, clientMsgId
-- returns {status, seq, acceptedAt}: OK -> seq, acceptedAt | ENDED -> '', ''
if redis.call('EXISTS', KEYS[3]) == 1 then
	return {'ENDED', '', ''}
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
