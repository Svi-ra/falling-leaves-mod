--[[
Falling Leaves: mod options (Build 42 PZAPI.ModOptions, Options > Mods), as Floppy Fabrics. Stage 8, DECISIONS D33.

- Enable: master switch (FallingLeaves_setEnabled).
- Leaf fall: multiplier on the live fall and the warm start, on top of the sandbox LeafFall (FallingLeaves_density).
- Falling leaves at most: cap on flying and sliding leaves (FallingLeaves_options).
- Leaves density: how densely the lying leaves are drawn, picture only (FallingLeaves_groundDensity, D49).
- Leaves on the ground / on roofs: drawing of the lying layer (FallingLeaves_options).

Combo indices are what ModOptions.ini stores: never reorder the items, append only. The Java side clamps every value.
Vanilla reads ModOptions.ini only when the options screen opens, so the saved values are loaded and applied at game
start as well; options:apply() runs after Accept has stored the new values.
]]

if not PZAPI or not PZAPI.ModOptions then return end

local FallingLeavesOptions = {}
local warned = {}

-- The Java globals are absent when ZombieBuddy did not load the jar: nothing to apply then.
local function call(name, ...)
    local fn = _G[name]
    if not fn then return end
    local ok, err = pcall(fn, ...)
    if not ok and not warned[name] then
        warned[name] = true
        print("[FallingLeaves] " .. name .. " failed: " .. tostring(err))
    end
end

-- moving leaves at most, by combo index
local qualityCaps = { 500, 1500, 3000 }

local options = PZAPI.ModOptions:create("FallingLeaves", "UI_FallingLeaves_Options")

if not FallingLeaves_setEnabled then
    options:addDescription("UI_FallingLeaves_JavaMissing")
end

FallingLeavesOptions.enable = options:addTickBox("enable", "UI_FallingLeaves_Enable", true, "UI_FallingLeaves_Enable_Tooltip")
FallingLeavesOptions.density = options:addSlider("density", "UI_FallingLeaves_Density", 0, 3, 0.1, 1, "UI_FallingLeaves_Density_Tooltip")
FallingLeavesOptions.quality = options:addComboBox("quality", "UI_FallingLeaves_Quality", "UI_FallingLeaves_Quality_Tooltip")
FallingLeavesOptions.quality:addItem("UI_FallingLeaves_Quality_Low")
FallingLeavesOptions.quality:addItem("UI_FallingLeaves_Quality_Medium")
FallingLeavesOptions.quality:addItem("UI_FallingLeaves_Quality_High", true)
FallingLeavesOptions.groundDensity = options:addSlider("groundDensity", "UI_FallingLeaves_GroundDensity", 0.1, 3, 0.1, 1, "UI_FallingLeaves_GroundDensity_Tooltip")
FallingLeavesOptions.lying = options:addTickBox("lying", "UI_FallingLeaves_Lying", true, "UI_FallingLeaves_Lying_Tooltip")
FallingLeavesOptions.roofs = options:addTickBox("roofs", "UI_FallingLeaves_Roofs", true, "UI_FallingLeaves_Roofs_Tooltip")

function FallingLeavesOptions.applyAll()
    call("FallingLeaves_setEnabled", FallingLeavesOptions.enable:getValue())
    call("FallingLeaves_density", FallingLeavesOptions.density:getValue())
    call("FallingLeaves_groundDensity", FallingLeavesOptions.groundDensity:getValue())
    local cap = qualityCaps[FallingLeavesOptions.quality:getValue()] or 3000
    call("FallingLeaves_options", cap, FallingLeavesOptions.lying:getValue(), FallingLeavesOptions.roofs:getValue())
end

function options:apply()
    FallingLeavesOptions.applyAll()
end

local function onGameStart()
    PZAPI.ModOptions:load()
    FallingLeavesOptions.applyAll()
end

Events.OnGameStart.Add(onGameStart)

return FallingLeavesOptions
