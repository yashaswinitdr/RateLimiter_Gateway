-- Token bucket. Redis runs a script from start to finish without running
-- any other command in between, so the read, the check and the write are one step.
--
-- KEYS[1] bucket key (a hash with two fields: tokens, updated_ms)
-- ARGV[1] capacity          most tokens the bucket can hold
-- ARGV[2] refill tokens     tokens added per refill period
-- ARGV[3] refill period ms
-- ARGV[4] tokens to take    1 = take a token, 0 = only look
--
-- Returns { allowed (1 or 0), whole tokens left, ms until next token, ms until full }

local capacity = tonumber(ARGV[1])
local tokens_per_ms = tonumber(ARGV[2]) / tonumber(ARGV[3])
local requested = tonumber(ARGV[4])

-- Use the Redis clock, so several app servers always agree on the time.
local time = redis.call('TIME')
local now_ms = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)

-- A missing key means a new client (or one idle long enough to refill): full bucket.
local bucket = redis.call('HMGET', KEYS[1], 'tokens', 'updated_ms')
local tokens = tonumber(bucket[1]) or capacity
local updated_ms = tonumber(bucket[2]) or now_ms

-- Add the tokens earned since the last allowed request, never above capacity.
local elapsed_ms = math.max(0, now_ms - updated_ms)
tokens = math.min(capacity, tokens + elapsed_ms * tokens_per_ms)

local allowed = 0
if tokens >= requested then
  allowed = 1
  tokens = tokens - requested
end

local ms_until_full = math.ceil((capacity - tokens) / tokens_per_ms)
local ms_until_next = 0
if tokens < 1 then
  ms_until_next = math.ceil((1 - tokens) / tokens_per_ms)
end

-- Save only when a token was taken. The key expires once the bucket would be full
-- again, because a full bucket and a missing key mean the same thing.
if allowed == 1 and requested > 0 then
  redis.call('HSET', KEYS[1],
    'tokens', string.format('%.6f', tokens),
    'updated_ms', string.format('%.0f', now_ms))
  redis.call('PEXPIRE', KEYS[1], ms_until_full)
end

return { allowed, math.floor(tokens), ms_until_next, ms_until_full }
