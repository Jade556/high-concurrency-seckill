local stockKey = KEYS[1]
local userKey = KEYS[2]
local userId = ARGV[1]

-- 1. 判断是否重复下单
if redis.call('sismember', userKey, userId) == 1 then
    return 2
end

-- 2. 判断库存
local stock = tonumber(redis.call('get', stockKey))
if stock == nil or stock <= 0 then
    return 0
end

-- 3. 扣减库存
redis.call('decr', stockKey)

-- 4. 记录用户已抢购
redis.call('sadd', userKey, userId)

return 1