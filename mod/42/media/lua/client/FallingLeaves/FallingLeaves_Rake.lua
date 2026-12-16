--[[
Falling Leaves: raking (plan §3.11, Stage 8, DECISIONS D33, D34).

With a leaf rake or a rake in the inventory, right-clicking the ground where our leaves lie offers "Rake Leaves".
It opens a two-step cursor (server/FallingLeaves/FallingLeaves_RakeCursor.lua: an ISBuildingObject like vanilla's
ISPickDungCursor, so it lives under server/, which loads after client/ and next to BuildingObjects/ISBuildingObject):
  1. choose the area to rake from: 1 x 1, 3 x 3 or 5 x 5 tiles (the Rotate key, R, cycles the size);
  2. choose the tile the pile goes on: at most 3 tiles outside the area, same floor. The cursor shows the area, the
     pile tile, a line between them and the footprint of the pile the raked leaves would make on open ground.
The player walks next to the area, takes the rake in both hands and rakes (vanilla "Rake" animation, longer for a
bigger area); at the end the leaves go into one pile on the chosen tile (FallingLeaves_rake), shaped by the Java
side: a cone in the open, leaning on walls and into corners, draped over curbs.

The leaves are a client-side visual layer, so in multiplayer the stroke is sent to the server, which relays it to the
other clients (server/FallingLeaves/FallingLeaves_Server.lua); each client moves its own leaves. The server stores
nothing. The action has no complete(): LuaTimedActionNew then treats it as a client-side action
(useCustomRemoteTimedActionSync, LuaTimedActionNew.java:82, 42.23), so it is not run again on the server.
]]

require "TimedActions/ISBaseTimedAction"

local MODULE = "FallingLeaves"
local SIZES = { 1, 3, 5 }   -- source area sides, tiles
local REACH = 3             -- the pile tile at most this far outside the area (Chebyshev), as Gameplay.RAKE_REACH
local MIN_LEAVES = 20       -- leaves under the cursor before the menu option shows / the area is accepted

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

--- Leaves on tiles [x0, x1] x [y0, y1] of plane z; 0 without the Java part or outside the leaf window.
local function leavesIn(x0, y0, x1, y1, z)
    if not FallingLeaves_leavesAt then return 0 end
    local n = 0
    for y = y0, y1 do
        for x = x0, x1 do
            local k = FallingLeaves_leavesAt(x, y, z)
            if k and k > 0 then n = n + k end
        end
    end
    return n
end

FallingLeaves_Rake.SIZES = SIZES
FallingLeaves_Rake.REACH = REACH
FallingLeaves_Rake.MIN_LEAVES = MIN_LEAVES
FallingLeaves_Rake.rakingAllowed = rakingAllowed
FallingLeaves_Rake.isRake = isRake
FallingLeaves_Rake.leavesIn = leavesIn

--- One stroke on this client (also the relayed strokes of other players).
function FallingLeaves_Rake.apply(x0, y0, x1, y1, z, dx, dy)
    if FallingLeaves_rake then
        return FallingLeaves_rake(x0, y0, x1, y1, z, dx, dy)
    end
    return 0
end

--- A local player's stroke: apply here, then tell the others.
function FallingLeaves_Rake.stroke(playerObj, src, dx, dy)
    FallingLeaves_Rake.apply(src.x0, src.y0, src.x1, src.y1, src.z, dx, dy)
    if isClient() then
        sendClientCommand(playerObj, MODULE, "rake",
            { x0 = src.x0, y0 = src.y0, x1 = src.x1, y1 = src.y1, z = src.z, dx = dx, dy = dy })
    end
end

local function onServerCommand(module, command, args)
    if module ~= MODULE or command ~= "rake" or type(args) ~= "table" then return end
    local x0, y0, x1, y1 = tonumber(args.x0), tonumber(args.y0), tonumber(args.x1), tonumber(args.y1)
    local z, dx, dy = tonumber(args.z), tonumber(args.dx), tonumber(args.dy)
    if not (x0 and y0 and x1 and y1 and z and dx and dy) then return end
    if not rakingAllowed() then return end
    FallingLeaves_Rake.apply(x0, y0, x1, y1, z, dx, dy)
end

Events.OnServerCommand.Add(onServerCommand)

-- --------------------------------------------------------------------------------------------- timed action

FallingLeavesRakeAction = ISBaseTimedAction:derive("FallingLeavesRakeAction")

function FallingLeavesRakeAction:isValid()
    return isRake(self.character:getPrimaryHandItem()) and rakingAllowed()
end

function FallingLeavesRakeAction:faceWork()
    -- rake towards the pile
    self.character:faceLocation(self.dx + 0.5, self.dy + 0.5)
end

function FallingLeavesRakeAction:waitToStart()
    self:faceWork()
    return self.character:shouldBeTurning()
end

function FallingLeavesRakeAction:update()
    self:faceWork()
    self.character:setMetabolicTarget(Metabolics.LightWork)
end

function FallingLeavesRakeAction:start()
    self:setActionAnim("Rake")
end

function FallingLeavesRakeAction:stop()
    ISBaseTimedAction.stop(self)
end

function FallingLeavesRakeAction:perform()
    FallingLeaves_Rake.stroke(self.character, self.src, self.dx, self.dy)
    ISBaseTimedAction.perform(self)
end

function FallingLeavesRakeAction:getDuration()
    if self.character:isTimedActionInstant() then
        return 1
    end
    local tiles = (self.src.x1 - self.src.x0 + 1) * (self.src.y1 - self.src.y0 + 1)
    return 40 + 25 * tiles
end

function FallingLeavesRakeAction:new(character, src, dx, dy)
    local o = ISBaseTimedAction.new(self, character)
    o.src = src
    o.dx = dx
    o.dy = dy
    o.maxTime = o:getDuration()
    return o
end

-- --------------------------------------------------------------------------------------------- context menu

local function onRake(worldobjects, player, rake)
    local playerObj = getSpecificPlayer(player)
    if not playerObj then return end
    getCell():setDrag(FallingLeavesRakeCursor:new(playerObj, rake), player)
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
    local rake = playerObj:getPrimaryHandItem()
    if not isRake(rake) then rake = playerObj:getInventory():getFirstEvalRecurse(isRake) end
    if not rake then return end
    local x, y, z = square:getX(), square:getY(), square:getZ()
    if leavesIn(x - 1, y - 1, x + 1, y + 1, z) < MIN_LEAVES then return end
    if test then return ISWorldObjectContextMenu.setTest() end
    context:addOption(getText("ContextMenu_FallingLeaves_Rake"), worldobjects, onRake, player, rake)
end

Events.OnFillWorldObjectContextMenu.Add(onFillMenu)
