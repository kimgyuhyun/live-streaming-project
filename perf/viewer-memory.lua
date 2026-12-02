-- EVAL_RO reads all live keys and allocator estimates at one Redis command boundary.
local ids = {}
for _, key in ipairs(redis.call('KEYS', 'viewers:*')) do
    local id, kind = key:match('^viewers:(%d+):(%a+)$')
    if id and (kind == 'rank' or kind == 'count') then
        ids[id] = true
    end
end

local rows = {}
for id in pairs(ids) do
    local rank = redis.call('MEMORY', 'USAGE', 'viewers:' .. id .. ':rank', 'SAMPLES', 0)
    local count = redis.call('MEMORY', 'USAGE', 'viewers:' .. id .. ':count', 'SAMPLES', 0)
    rows[#rows + 1] = {id, rank, count}
end
table.sort(rows, function(a, b) return tonumber(a[1]) < tonumber(b[1]) end)

local used = redis.call('INFO', 'memory'):match('\r\nused_memory:(%d+)\r\n')
return {redis.call('TIME'), tonumber(used) or false, rows}
