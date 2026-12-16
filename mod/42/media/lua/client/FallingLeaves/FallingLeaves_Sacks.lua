--[[
Falling Leaves: context menu for sacks of leaves (DECISIONS D35); the actions are in
shared/FallingLeaves/FallingLeaves_SackActions.lua.

On the ground, outside:
  "Pack Leaves into Sack"  - with an empty sack (Base.EmptySandbag) and at least a sackful of leaves on the 3 x 3 tiles
                             around (thickest first, so a raked pile goes first); greyed out with the count otherwise;
  "Empty Leaves Here"      - with a sack of leaves: they go back on the ground as a pile on that tile.
On a composter:
  "Add Sacks of Leaves"    - walks there and puts every sack of leaves into it (vanilla transfer); the composter
                             makes compost of them by vanilla rules and leaves the empty sacks inside.
Also: the leaf moves of other players' sacks arrive here from the server (commands "take" and "drop").
]]

local MODULE = "FallingLeaves"
local SACK_TYPE = "LeafSack"
local EMPTY_TYPE = "EmptySandbag"
local SHOW_FROM = 100 -- leaves around before the (greyed) pack option shows at all

local function allowed()
    local sv = SandboxVars and SandboxVars.FallingLeaves
    return FallingLeaves_takeLeaves ~= nil and (not sv or sv.Raking ~= false)
end

local function sackLeaves()
    return FallingLeaves_sackLeaves and FallingLeaves_sackLeaves() or FallingLeaves_SACK_LEAVES
end

local function isEmptySack(item)
    if item:getFullType() ~= "Base." .. EMPTY_TYPE then return false end
    -- an empty sack is a container: only one with nothing inside it
    return not instanceof(item, "InventoryContainer") or item:getItemContainer():isEmpty()
end

local function isLeafSack(item)
    return item:getFullType() == "FallingLeaves." .. SACK_TYPE
end

local function onPack(worldobjects, player, square, sack)
    local playerObj = getSpecificPlayer(player)
    if not playerObj then return end
    local x, y, z = square:getX(), square:getY(), square:getZ()
    ISWorldObjectContextMenu.transferIfNeeded(playerObj, sack)
    if not luautils.walkAdj(playerObj, square, true) then return end
    local colours = FallingLeaves_sackColours and FallingLeaves_sackColours(x, y, z) or ""
    ISTimedActionQueue.add(FallingLeavesPackAction:new(playerObj, sack, x, y, z, colours))
end

local function onEmpty(worldobjects, player, square, sack)
    local playerObj = getSpecificPlayer(player)
    if not playerObj then return end
    ISWorldObjectContextMenu.transferIfNeeded(playerObj, sack)
    if not luautils.walkAdj(playerObj, square, true) then return end
    ISTimedActionQueue.add(FallingLeavesEmptyAction:new(playerObj, sack, square:getX(), square:getY(), square:getZ()))
end

local function onCompost(worldobjects, player, compost, sacks)
    local playerObj = getSpecificPlayer(player)
    if not playerObj or not compost:getContainer() then return end
    if not luautils.walkAdj(playerObj, compost:getSquare(), true) then return end
    for _, sack in ipairs(sacks) do
        ISTimedActionQueue.add(ISInventoryTransferAction:new(playerObj, sack, sack:getContainer(), compost:getContainer()))
    end
end

local function findCompost(worldobjects)
    for _, v in ipairs(worldobjects) do
        if instanceof(v, "IsoCompost") then return v end
        local sq = v:getSquare()
        if sq then
            local objects = sq:getSpecialObjects()
            for i = 0, objects:size() - 1 do
                local o = objects:get(i)
                if instanceof(o, "IsoCompost") then return o end
            end
        end
    end
    return nil
end

local function onFillMenu(player, context, worldobjects, test)
    if not allowed() then return end
    local playerObj = getSpecificPlayer(player)
    if not playerObj or playerObj:getVehicle() then return end
    local inv = playerObj:getInventory()

    local compost = findCompost(worldobjects)
    if compost and compost:getContainer() then
        local list = inv:getAllEvalRecurse(isLeafSack)
        if list:size() > 0 then
            if test then return ISWorldObjectContextMenu.setTest() end
            local sacks = {}
            for i = 0, list:size() - 1 do sacks[#sacks + 1] = list:get(i) end
            context:addOption(getText("ContextMenu_FallingLeaves_AddLeafSacks") .. " (" .. #sacks .. ")",
                worldobjects, onCompost, player, compost, sacks)
        end
        return
    end

    local square
    for _, v in ipairs(worldobjects) do
        square = v:getSquare()
        if square then break end
    end
    if not square or not square:isOutside() then return end
    local x, y, z = square:getX(), square:getY(), square:getZ()

    local empty = inv:getFirstEvalRecurse(isEmptySack)
    if empty then
        local n = FallingLeaves_leavesAround(x, y, z) or -1
        if n >= SHOW_FROM then
            if test then return ISWorldObjectContextMenu.setTest() end
            local need = sackLeaves()
            local option = context:addOption(getText("ContextMenu_FallingLeaves_PackLeaves"), worldobjects, onPack,
                player, square, empty)
            if n < need then
                option.notAvailable = true
                local tip = ISWorldObjectContextMenu.addToolTip()
                tip.description = getText("ContextMenu_FallingLeaves_NotEnoughLeaves", tostring(math.floor(n)), tostring(need))
                option.toolTip = tip
            end
        end
    end

    local sack = inv:getFirstEvalRecurse(isLeafSack)
    if sack and FallingLeaves_canPile and FallingLeaves_canPile(x, y, z) then
        if test then return ISWorldObjectContextMenu.setTest() end
        context:addOption(getText("ContextMenu_FallingLeaves_EmptyLeaves"), worldobjects, onEmpty, player, square, sack)
    end
end

Events.OnFillWorldObjectContextMenu.Add(onFillMenu)

local function onServerCommand(module, command, args)
    if module ~= MODULE or type(args) ~= "table" then return end
    if command ~= "take" and command ~= "drop" then return end
    if not allowed() then return end
    local x, y, z, n = tonumber(args.x), tonumber(args.y), tonumber(args.z), tonumber(args.n)
    if not (x and y and z and n) then return end
    if command == "take" then
        FallingLeaves_takeLeaves(x, y, z, n)
    else
        FallingLeaves_dropLeaves(x, y, z, n, type(args.c) == "string" and args.c or "")
    end
end

Events.OnServerCommand.Add(onServerCommand)
