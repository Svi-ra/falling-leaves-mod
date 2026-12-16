-- Falling Leaves: one status line per world in console.txt, for bug reports (console rule, ConsoleOutputTest).
-- FallingLeaves_status is a Java global (LuaApi); it is missing when ZombieBuddy did not load the jar.

local function logStatus()
    if FallingLeaves_status then
        FallingLeaves_status()
    end
end

Events.OnGameStart.Add(logStatus)
