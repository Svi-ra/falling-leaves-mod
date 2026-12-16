--[[
Falling Leaves: sacks of leaves (DECISIONS D35). Two timed actions, in shared/ because in multiplayer the server
rebuilds a timed action from its new() arguments and runs complete() itself (NetTimedAction.java:135, 42.23):

  FallingLeavesPackAction  - an empty sack (Base.EmptySandbag) is filled from the leaves around a tile and becomes
                             a FallingLeaves.LeafSack;
  FallingLeavesEmptyAction - a sack of leaves is emptied onto a tile as a pile and becomes an empty sack again.

The split follows what lives where: the leaves are a client-side layer (D3), so perform() - run on the acting client
(LuaTimedActionNew.java:163) - moves the leaves and tells the server, which relays it to the other clients
(FallingLeaves_Server.lua); the sack is a real item, so complete() - run by the server in MP and locally in SP
(LuaTimedActionNew.java:174) - swaps it. The colours of the leaves ride on the sack (modData "colours", written at
packing time from FallingLeaves_sackColours) so they come out as they went in. A sack in a composter turns into 20 %
compost by vanilla rules (media/scripts/FallingLeaves_items.txt).
]]

require "TimedActions/ISBaseTimedAction"

local MODULE = "FallingLeaves"
local SACK = "FallingLeaves.LeafSack"
local EMPTY = "Base.EmptySandbag"
FallingLeaves_SACK_LEAVES = 1000 -- as Gameplay.SACK_LEAVES; the client checks FallingLeaves_sackLeaves()

local function hasItem(character, item)
    if not item then return false end
    if isClient() then
        return character:getInventory():containsID(item:getID())
    end
    return character:getInventory():contains(item)
end

local function swap(character, item, newType, colours)
    local inv = character:getInventory()
    local primary = character:getPrimaryHandItem() == item
    local secondary = character:getSecondaryHandItem() == item
    if primary then character:setPrimaryHandItem(nil) end
    if secondary then character:setSecondaryHandItem(nil) end
    inv:Remove(item)
    sendRemoveItemFromContainer(inv, item)
    local made = inv:AddItem(newType)
    if made and colours then
        made:getModData().colours = colours
    end
    if made then
        sendAddItemToContainer(inv, made)
    end
    return made
end

-- ------------------------------------------------------------------------------------------------ pack

FallingLeavesPackAction = ISBaseTimedAction:derive("FallingLeavesPackAction")

function FallingLeavesPackAction:isValid()
    return hasItem(self.character, self.sack)
end

function FallingLeavesPackAction:waitToStart()
    self.character:faceLocation(self.x + 0.5, self.y + 0.5)
    return self.character:shouldBeTurning()
end

function FallingLeavesPackAction:update()
    self.character:faceLocation(self.x + 0.5, self.y + 0.5)
    self.character:setMetabolicTarget(Metabolics.LightWork)
end

function FallingLeavesPackAction:start()
    self:setActionAnim("Loot")
    self.character:SetVariable("LootPosition", "Low")
    self:setOverrideHandModels(nil, nil)
    self.sound = self.character:playSound("StoreItemSack")
end

function FallingLeavesPackAction:stop()
    ISBaseTimedAction.stop(self)
end

function FallingLeavesPackAction:perform()
    -- the leaves: this client, then the others through the server
    if FallingLeaves_takeLeaves then
        FallingLeaves_takeLeaves(self.x, self.y, self.z, FallingLeaves_SACK_LEAVES)
    end
    if isClient() then
        sendClientCommand(self.character, MODULE, "take",
            { x = self.x, y = self.y, z = self.z, n = FallingLeaves_SACK_LEAVES })
    end
    ISBaseTimedAction.perform(self)
end

function FallingLeavesPackAction:complete()
    if not hasItem(self.character, self.sack) then return false end
    swap(self.character, self.sack, SACK, self.colours)
    return true
end

function FallingLeavesPackAction:getDuration()
    if self.character:isTimedActionInstant() then return 1 end
    return 150
end

function FallingLeavesPackAction:new(character, sack, x, y, z, colours)
    local o = ISBaseTimedAction.new(self, character)
    o.sack = sack
    o.x, o.y, o.z = x, y, z
    o.colours = colours or ""
    o.maxTime = o:getDuration()
    return o
end

-- ------------------------------------------------------------------------------------------------ empty

FallingLeavesEmptyAction = ISBaseTimedAction:derive("FallingLeavesEmptyAction")

function FallingLeavesEmptyAction:isValid()
    return hasItem(self.character, self.sack)
end

function FallingLeavesEmptyAction:waitToStart()
    self.character:faceLocation(self.x + 0.5, self.y + 0.5)
    return self.character:shouldBeTurning()
end

function FallingLeavesEmptyAction:update()
    self.character:faceLocation(self.x + 0.5, self.y + 0.5)
end

function FallingLeavesEmptyAction:start()
    self:setActionAnim("Loot")
    self.character:SetVariable("LootPosition", "Low")
    self:setOverrideHandModels(nil, nil)
    self.sound = self.character:playSound("StoreItemSack")
end

function FallingLeavesEmptyAction:stop()
    ISBaseTimedAction.stop(self)
end

function FallingLeavesEmptyAction:perform()
    local colours = self.sack:getModData().colours or ""
    if FallingLeaves_dropLeaves then
        FallingLeaves_dropLeaves(self.x, self.y, self.z, FallingLeaves_SACK_LEAVES, colours)
    end
    if isClient() then
        sendClientCommand(self.character, MODULE, "drop",
            { x = self.x, y = self.y, z = self.z, n = FallingLeaves_SACK_LEAVES, c = colours })
    end
    ISBaseTimedAction.perform(self)
end

function FallingLeavesEmptyAction:complete()
    if not hasItem(self.character, self.sack) then return false end
    swap(self.character, self.sack, EMPTY, nil)
    return true
end

function FallingLeavesEmptyAction:getDuration()
    if self.character:isTimedActionInstant() then return 1 end
    return 80
end

function FallingLeavesEmptyAction:new(character, sack, x, y, z)
    local o = ISBaseTimedAction.new(self, character)
    o.sack = sack
    o.x, o.y, o.z = x, y, z
    o.maxTime = o:getDuration()
    return o
end
