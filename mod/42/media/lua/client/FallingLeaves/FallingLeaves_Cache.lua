-- Falling Leaves: writes the lying leaves to the client cache whenever the game saves (DECISIONS D32).
-- OnSave fires inside GameWindow.save, also on the save before quitting to the menu. FallingLeaves_save is a Java
-- global (LuaApi); it is missing when ZombieBuddy did not load the jar.

local function onSave()
    if FallingLeaves_save then
        FallingLeaves_save()
    end
end

Events.OnSave.Add(onSave)
