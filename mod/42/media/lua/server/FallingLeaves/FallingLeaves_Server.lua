--[[
Falling Leaves: multiplayer relay for raking (plan §3.11, DECISIONS D33). The leaves exist only on the clients, so the
server keeps nothing: it checks the numbers and the sandbox option and passes a rake stroke on to every other client.
The Java part is client-only (media/java/client), so nothing else of the mod runs here.
]]

if not isServer() then return end

local MODULE = "FallingLeaves"

local function onClientCommand(module, command, player, args)
    if module ~= MODULE or command ~= "rake" or type(args) ~= "table" then return end
    local sv = SandboxVars and SandboxVars.FallingLeaves
    if sv and sv.Raking == false then return end
    local x, y, z, r = tonumber(args.x), tonumber(args.y), tonumber(args.z), tonumber(args.r)
    if not (x and y and z and r) then return end
    -- the stroke must be near the player who sent it (one tile of walking slack beyond the rake's reach)
    if math.abs(player:getX() - x) > 4 or math.abs(player:getY() - y) > 4 then return end
    local out = { x = math.floor(x), y = math.floor(y), z = math.floor(z), r = math.max(0, math.min(3, math.floor(r))) }
    local players = getOnlinePlayers()
    for i = 0, players:size() - 1 do
        local p = players:get(i)
        if p ~= player then
            sendServerCommand(p, MODULE, "rake", out)
        end
    end
end

Events.OnClientCommand.Add(onClientCommand)
