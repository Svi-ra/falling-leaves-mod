-- Falling Leaves: sandbox options (media/sandbox-options.txt, Stage 8, DECISIONS D33) into the Java side. In MP the
-- server's SandboxVars arrive before OnGameStart; an admin's change during the game is picked up within ten game
-- minutes. FallingLeaves_sandbox is a Java global (LuaApi); it is missing when ZombieBuddy did not load the jar.

local last

local function apply()
    if not FallingLeaves_sandbox then return end
    local sv = SandboxVars and SandboxVars.FallingLeaves or {}
    local footsteps = sv.Footsteps ~= false
    local raking = sv.Raking ~= false
    local rot = tonumber(sv.RotSpeed) or 1
    local fall = tonumber(sv.LeafFall) or 1
    local key = tostring(footsteps) .. tostring(raking) .. rot .. "/" .. fall
    if key == last then return end
    last = key
    FallingLeaves_sandbox(footsteps, raking, rot, fall)
end

Events.OnGameStart.Add(apply)
Events.EveryTenMinutes.Add(apply)
