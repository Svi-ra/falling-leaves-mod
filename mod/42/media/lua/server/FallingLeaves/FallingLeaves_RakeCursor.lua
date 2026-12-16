--[[
Falling Leaves: the two-step rake cursor (DECISIONS D34), opened by "Rake Leaves" (client/FallingLeaves/
FallingLeaves_Rake.lua). An ISBuildingObject like vanilla's ISPickDungCursor, so it sits under server/ as they do:
ISBuildingObject is defined in server/BuildingObjects, which loads after client/ (42.23: a require of it from client/
failed at load, console 2026-12-16). Runs on the client only; the server never opens a cursor.
]]

require "BuildingObjects/ISBuildingObject"

if not FallingLeaves_Rake then return end -- dedicated server: no client Lua, no cursor

local R = FallingLeaves_Rake
local SIZES, REACH, MIN_LEAVES = R.SIZES, R.REACH, R.MIN_LEAVES
local rakingAllowed, isRake, leavesIn = R.rakingAllowed, R.isRake, R.leavesIn

FallingLeavesRakeCursor = ISBuildingObject:derive("FallingLeavesRakeCursor")

function FallingLeavesRakeCursor:new(character, rake)
    local o = {}
    setmetatable(o, self)
    self.__index = self
    o:init()
    o.character = character
    o.player = character:getPlayerNum()
    o.skipBuildAction = true
    o.noNeedHammer = true
    o.rake = rake
    o.sizeIndex = 2
    o.step = 1
    return o
end

--- Source area for the cursor on (x, y): x0, y0, x1, y1.
function FallingLeavesRakeCursor:area(x, y)
    local n = SIZES[self.sizeIndex]
    local h = math.floor(n / 2)
    return x - h, y - h, x - h + n - 1, y - h + n - 1
end

function FallingLeavesRakeCursor:destOk(x, y, z)
    local s = self.src
    if not s or z ~= s.z then return false end
    local far = math.max(s.x0 - x, x - s.x1, s.y0 - y, y - s.y1)
    if far > REACH then return false end
    local sq = getCell():getGridSquare(x, y, z)
    if sq and not sq:isOutside() then return false end
    return FallingLeaves_canPile and FallingLeaves_canPile(x, y, z) or false
end

function FallingLeavesRakeCursor:isValid(square)
    if not rakingAllowed() then return false end
    local x, y, z = square:getX(), square:getY(), square:getZ()
    if self.step == 1 then
        local x0, y0, x1, y1 = self:area(x, y)
        return leavesIn(x0, y0, x1, y1, z) >= MIN_LEAVES
    end
    return self:destOk(x, y, z)
end

local function colour(good)
    local c = good and getCore():getGoodHighlitedColor() or getCore():getBadHighlitedColor()
    return c:getR(), c:getG(), c:getB()
end

function FallingLeavesRakeCursor:render(x, y, z, square)
    if self.step == 1 then
        local x0, y0, x1, y1 = self:area(x, y)
        local r, g, b = colour(square and self:isValid(square))
        renderIsoRect(x0 + 1, y0 + 1, z, x1 - x0 + 1, r, g, b, 0.6, 1)
        return
    end
    local s = self.src
    renderIsoRect(s.x0 + 1, s.y0 + 1, s.z, s.x1 - s.x0 + 1, 0.9, 0.75, 0.3, 0.7, 1)
    local ok = self:destOk(x, y, z)
    local r, g, b = colour(ok)
    renderIsoRect(x + 1, y + 1, z, 1, r, g, b, 0.8, 2)
    local sx, sy = (s.x0 + s.x1 + 1) / 2, (s.y0 + s.y1 + 1) / 2
    renderIsoLine(sx, sy, z, x + 0.5, y + 0.5, z, 1, r, g, b, 0.6)
    if ok and FallingLeaves_pileRadius and self.srcLeaves and self.srcLeaves > 0 then
        local rad = FallingLeaves_pileRadius(self.srcLeaves)
        if rad and rad > 0.05 then
            renderIsoCircle(x + 0.5, y + 0.5, z, rad, 24, 1, r, g, b, 0.6)
        end
    end
end

function FallingLeavesRakeCursor:walkTo(x, y, z)
    if self.step == 1 then return true end
    -- next to the square of the area nearest to the player
    local s = self.src
    local p = self.character
    local best, bestD
    for yy = s.y0, s.y1 do
        for xx = s.x0, s.x1 do
            local sq = getCell():getGridSquare(xx, yy, s.z)
            if sq then
                local d = IsoUtils.DistanceTo(p:getX(), p:getY(), xx + 0.5, yy + 0.5)
                if not bestD or d < bestD then
                    best, bestD = sq, d
                end
            end
        end
    end
    if not best then return false end
    if p:getCurrentSquare() == best then return true end
    return luautils.walkAdj(p, best, true)
end

function FallingLeavesRakeCursor:create(x, y, z)
    if self.step == 1 then
        local x0, y0, x1, y1 = self:area(x, y)
        self.src = { x0 = x0, y0 = y0, x1 = x1, y1 = y1, z = z }
        self.srcLeaves = leavesIn(x0, y0, x1, y1, z)
        self.step = 2
        return
    end
    local playerObj = self.character
    ISWorldObjectContextMenu.equip(playerObj, playerObj:getPrimaryHandItem(), isRake, true, true)
    ISTimedActionQueue.add(FallingLeavesRakeAction:new(playerObj, self.src, x, y))
    getCell():setDrag(nil, self.player)
end

function FallingLeavesRakeCursor:rotateKey(key)
    if self.step ~= 1 or not getCore():isKey(KeybindId.ROTATE_BUILDING, key) then return end
    self.sizeIndex = self.sizeIndex % #SIZES + 1
end

function FallingLeavesRakeCursor:onJoypadPressButton(joypadIndex, joypadData, button)
    if button == Joypad.YButton then
        return self:rotateKey(getCore():getKey(KeybindId.ROTATE_BUILDING))
    end
    return ISBuildingObject.onJoypadPressButton(self, joypadIndex, joypadData, button)
end

function FallingLeavesRakeCursor:getAPrompt()
    return getText(self.step == 1 and "ContextMenu_FallingLeaves_RakeFrom" or "ContextMenu_FallingLeaves_RakeTo")
end

function FallingLeavesRakeCursor:getYPrompt()
    return self.step == 1 and getText("ContextMenu_ChangeRadius") or nil
end

function FallingLeavesRakeCursor:getLBPrompt() return nil end
function FallingLeavesRakeCursor:getRBPrompt() return nil end

-- The Rotate key reaches drag:rotateKey through vanilla's own OnKeyPressed handler for player 0
-- (ISBuildingObject.lua:607, 42.23); a joypad's Y button through onJoypadPressButton above.
