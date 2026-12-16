--[[
Falling Leaves: raking (plan §3.11, Stage 8, DECISIONS D33).

With a leaf rake or a rake in the inventory, right-clicking the ground where our leaves lie offers "Rake Leaves": the
player walks next to the tile, equips the rake (two hands) and rakes with vanilla's "Rake" animation (as ISClearAshes
does with a broom). At the end the leaves on the 3 x 3 tiles around go into one pile on the clicked tile
(FallingLeaves_rake). The leaves are a client-side visual layer, so in multiplayer the stroke is sent to the server,
which relays it to the other clients (server/FallingLeaves/FallingLeaves_Server.lua); each client moves its own
leaves. The server stores nothing.

The action has no complete(): LuaTimedActionNew then treats it as a client-side action (useCustomRemoteTimedActionSync,
LuaTimedActionNew.java:82, 42.23), so it is not run again on the server.
]]

require "TimedActions/ISBaseTimedAction"

local MODULE = "FallingLeaves"
local RADIUS = 1          -- tiles around the clicked one
local MIN_LEAVES = 20     -- leaves on the 3 x 3 tiles before the option shows

FallingLeaves_Rake = FallingLeaves_Rake or {}

local function rakingAllowed()
    local sv = SandboxVars and SandboxVars.FallingLeaves
    return not sv or sv.Raking ~= false
end

local function isRake(item)
    if not item or item:isBroken() then return false end
    local t = item:getType()
    return t == "LeafRake" or t == "Rake"
end

--- Leaves on the tiles within RADIUS of (x, y, z); 0 when the Java part is missing or the tiles are outside the window.
local function leavesAround(x, y, z)
    if not FallingLeaves_leavesAt then return 0 end
    local n = 0
    for dy = -RADIUS, RADIUS do
        for dx = -RADIUS, RADIUS do
            local k = FallingLeaves_leavesAt(x + dx, y + dy, z)
            if k and k > 0 then n = n + k end
        end
    end
    return n
end

--- One stroke on this client (also the relayed strokes of other players).
function FallingLeaves_Rake.apply(x, y, z, r)
    if FallingLeaves_rake then
        return FallingLeaves_rake(x, y, z, r)
    end
    return 0
end

--- A local player's stroke: apply here, then tell the others.
function FallingLeaves_Rake.stroke(playerObj, x, y, z)
    FallingLeaves_Rake.apply(x, y, z, RADIUS)
    if isClient() then
        sendClientCommand(playerObj, MODULE, "rake", { x = x, y = y, z = z, r = RADIUS })
    end
end

local function onServerCommand(module, command, args)
    if module ~= MODULE or command ~= "rake" or type(args) ~= "table" then return end
    local x, y, z, r = tonumber(args.x), tonumber(args.y), tonumber(args.z), tonumber(args.r)
    if not (x and y and z and r) then return end
    if not rakingAllowed() then return end
    FallingLeaves_Rake.apply(x, y, z, r)
end

Events.OnServerCommand.Add(onServerCommand)

-- --------------------------------------------------------------------------------------------- timed action

FallingLeavesRakeAction = ISBaseTimedAction:derive("FallingLeavesRakeAction")

function FallingLeavesRakeAction:isValid()
    return isRake(self.character:getPrimaryHandItem()) and rakingAllowed()
end

function FallingLeavesRakeAction:waitToStart()
    self.character:faceLocation(self.x + 0.5, self.y + 0.5)
    return self.character:shouldBeTurning()
end

function FallingLeavesRakeAction:update()
    self.character:faceLocation(self.x + 0.5, self.y + 0.5)
    self.character:setMetabolicTarget(Metabolics.LightWork)
end

function FallingLeavesRakeAction:start()
    self:setActionAnim("Rake")
end

function FallingLeavesRakeAction:stop()
    ISBaseTimedAction.stop(self)
end

function FallingLeavesRakeAction:perform()
    FallingLeaves_Rake.stroke(self.character, self.x, self.y, self.z)
    ISBaseTimedAction.perform(self)
end

function FallingLeavesRakeAction:getDuration()
    if self.character:isTimedActionInstant() then
        return 1
    end
    return 120
end

function FallingLeavesRakeAction:new(character, x, y, z)
    local o = ISBaseTimedAction.new(self, character)
    o.x = x
    o.y = y
    o.z = z
    o.maxTime = o:getDuration()
    return o
end

-- --------------------------------------------------------------------------------------------- context menu

local function onRake(worldobjects, player, square)
    local playerObj = getSpecificPlayer(player)
    if not playerObj or not square then return end
    if luautils.walkAdj(playerObj, square) then
        ISWorldObjectContextMenu.equip(playerObj, playerObj:getPrimaryHandItem(), isRake, true, true)
        ISTimedActionQueue.add(FallingLeavesRakeAction:new(playerObj, square:getX(), square:getY(), square:getZ()))
    end
end

local function onFillMenu(player, context, worldobjects, test)
    if not FallingLeaves_rake or not rakingAllowed() then return end
    local square
    for _, v in ipairs(worldobjects) do
        square = v:getSquare()
        if square then break end
    end
    if not square or not square:isOutside() then return end
    local playerObj = getSpecificPlayer(player)
    if not playerObj or playerObj:getVehicle() then return end
    if not isRake(playerObj:getPrimaryHandItem()) and not playerObj:getInventory():getFirstEvalRecurse(isRake) then return end
    if leavesAround(square:getX(), square:getY(), square:getZ()) < MIN_LEAVES then return end
    if test then return ISWorldObjectContextMenu.setTest() end
    context:addOption(getText("ContextMenu_FallingLeaves_Rake"), worldobjects, onRake, player, square)
end

Events.OnFillWorldObjectContextMenu.Add(onFillMenu)
