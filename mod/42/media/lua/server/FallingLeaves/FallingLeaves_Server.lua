--[[
Falling Leaves: multiplayer relay for raking (plan §3.11, DECISIONS D33, D34). The leaves exist only on the clients, so the
server keeps nothing: it checks the numbers and the sandbox option and passes a rake stroke on to every other client.
The Java part is client-only (media/java/client), so nothing else of the mod runs here.
]]

if not isServer() then return end

local MODULE = "FallingLeaves"

local function onClientCommand(module, command, player, args)
    if module ~= MODULE or command ~= "rake" or type(args) ~= "table" then return end
    local sv = SandboxVars and SandboxVars.FallingLeaves
    if sv and sv.Raking == false then return end
    local x0, y0, x1, y1 = tonumber(args.x0), tonumber(args.y0), tonumber(args.x1), tonumber(args.y1)
    local z, dx, dy = tonumber(args.z), tonumber(args.dx), tonumber(args.dy)
    if not (x0 and y0 and x1 and y1 and z and dx and dy) then return end
    x0, y0, x1, y1 = math.floor(math.min(x0, x1)), math.floor(math.min(y0, y1)), math.floor(math.max(x0, x1)), math.floor(math.max(y0, y1))
    z, dx, dy = math.floor(z), math.floor(dx), math.floor(dy)
    -- at most 5 x 5 tiles, the pile at most 3 tiles outside them (as Gameplay.RAKE_MAX_SIDE / RAKE_REACH)
    if x1 - x0 >= 5 or y1 - y0 >= 5 then return end
    if math.max(x0 - dx, dx - x1, y0 - dy, dy - y1) > 3 then return end
    -- the area must be next to the player who sent it (two tiles of slack for walking)
    local px, py = player:getX(), player:getY()
    if px < x0 - 3 or px > x1 + 4 or py < y0 - 3 or py > y1 + 4 then return end
    local out = { x0 = x0, y0 = y0, x1 = x1, y1 = y1, z = z, dx = dx, dy = dy }
    local players = getOnlinePlayers()
    for i = 0, players:size() - 1 do
        local p = players:get(i)
        if p ~= player then
            sendServerCommand(p, MODULE, "rake", out)
        end
    end
end

Events.OnClientCommand.Add(onClientCommand)

-- Sacks (D35): an emptied or filled sack moves leaves around one tile next to the player; relayed the same way.
-- The item swap itself is the timed action's complete(), which the server runs; this is only the leaf layer.
local function onSackCommand(module, command, player, args)
    if module ~= MODULE or (command ~= "take" and command ~= "drop") or type(args) ~= "table" then return end
    local sv = SandboxVars and SandboxVars.FallingLeaves
    if sv and sv.Raking == false then return end
    local x, y, z, n = tonumber(args.x), tonumber(args.y), tonumber(args.z), tonumber(args.n)
    if not (x and y and z and n) then return end
    x, y, z, n = math.floor(x), math.floor(y), math.floor(z), math.max(0, math.min(1000, math.floor(n)))
    if math.abs(player:getX() - x - 0.5) > 3 or math.abs(player:getY() - y - 0.5) > 3 then return end
    local out = { x = x, y = y, z = z, n = n }
    if command == "drop" then
        local c = type(args.c) == "string" and args.c or ""
        if #c > 200 then c = "" end
        out.c = c
    end
    local players = getOnlinePlayers()
    for i = 0, players:size() - 1 do
        local p = players:get(i)
        if p ~= player then
            sendServerCommand(p, MODULE, command, out)
        end
    end
end

Events.OnClientCommand.Add(onSackCommand)
