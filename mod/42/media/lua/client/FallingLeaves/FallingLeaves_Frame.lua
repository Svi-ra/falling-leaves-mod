-- Falling Leaves: drives the Java simulation once per game frame and draws the debug overlay text (DECISIONS D23).
-- OnTickEvenPaused fires once per GameWindow.logic(), also while paused, after LineDrawer.clear(), so the debug lines
-- the Java side queues here are drawn in the same frame. The globals are missing when ZombieBuddy did not load the jar.

local function onFrame()
    if FallingLeaves_frame then
        FallingLeaves_frame()
    end
end

local function onPostUIDraw()
    if not FallingLeaves_overlayText then return end
    local text = FallingLeaves_overlayText()
    if not text or text == "" then return end
    local y = 70
    for line in string.gmatch(text, "[^\n]+") do
        getTextManager():DrawString(UIFont.Small, 70, y, line, 1, 0.95, 0.3, 1)
        y = y + 16
    end
end

Events.OnTickEvenPaused.Add(onFrame)
Events.OnPostUIDraw.Add(onPostUIDraw)
