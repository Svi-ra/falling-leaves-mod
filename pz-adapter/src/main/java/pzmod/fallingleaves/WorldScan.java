package pzmod.fallingleaves;

import java.util.List;
import zombie.core.properties.PropertyContainer;
import zombie.erosion.ErosionData;
import zombie.iso.BuildingDef;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.objects.IsoTree;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteInstance;
import pzmod.fallingleaves.core.collide.ObstacleGrid;

/**
 * Reads one ground-level square of the game into {@link TileObstacles} and its tree (plan §3.5, §3.8; RECON §4–§5).
 * Main thread only; no allocation.
 * <ul>
 * <li>Building: {@code getRoom() != null} (RECON §4: the same test as vanilla snow) → a block as tall as the building
 *     ({@code BuildingDef.getMaxLevel() + 1} levels of √6 m, plus 0.5 m of roof), surface roof.</li>
 * <li>Edges from the square's merged flags: {@code HoppableN/W} → fence 1 m, {@code TallHoppableN/W} → fence 2 m,
 *     any other {@code WallN/W/NW}, {@code collideN/W}, {@code DoorWallN/W}, {@code WindowN/W} → wall one level high.
 *     A fence lets air through by its sprite's {@code Material}: {@code MetalWire} (chain-link) 0.7,
 *     {@code MetalBars} (railings) 0.8, anything else solid (tile definitions, 42.23).</li>
 * <li>{@code solid} (furniture, crates) → block 1.5 m without floor; {@code solidtrans} without a tree (hedges,
 *     bushes) → porous block 1 m.</li>
 * <li>Floor sprite {@code blends_street_01*} or {@code floors_exterior_street_01*} → asphalt (vanilla road material, {@code ParameterVehicleRoadMaterial}).</li>
 * <li>Curbs: {@link Curbs} by sprite name, of objects and of their attached sprites (a curb is an overlay attached to
 *     the floor, seen in game 42.23 at Muldraugh). Trees: {@link IsoTree}; evergreens (the three {@code TreeInit(…, true)} of
 *     {@code NatureTrees}) do not shed.</li>
 * </ul>
 */
final class WorldScan {
    private WorldScan() {}

    /** Tree found by the last {@link #scan}: size 1..8 (0 = none, or an evergreen), erosion magic number. */
    static int treeSize;
    static float treeMagic;
    /** Its species, an index into {@link TreeSpecies#NAMES} (D47). */
    static int treeSpecies;

    static void scan(IsoGridSquare sq, TileObstacles t) {
        t.reset();
        treeSize = 0;
        if (sq == null) return;
        if (sq.getRoom() != null) {
            BuildingDef def = sq.getBuildingDef();
            int levels = def == null ? 1 : Math.max(1, def.getMaxLevel() + 1);
            t.blockHeight = levels * TileObstacles.LEVEL_M + TileObstacles.ROOF_LIFT;
            t.blockSurface = ObstacleGrid.SURFACE_ROOF;
            return;
        }
        IsoObject floor = sq.getFloor();
        String floorName = spriteName(floor);
        if (floorName != null && (floorName.startsWith("blends_street_01") || floorName.startsWith("floors_exterior_street_01")))
            t.ground = ObstacleGrid.SURFACE_ASPHALT;

        IsoTree tree = null;
        float nPerm = 0f, wPerm = 0f;
        List<IsoObject> objs = sq.getObjects();
        for (int k = 0, n = objs.size(); k < n; k++) {
            IsoObject obj = objs.get(k);
            if (obj == null) continue;
            if (obj instanceof IsoTree tr) tree = tr;
            IsoSprite spr = obj.getSprite();
            if (spr == null) continue;
            t.curbs |= Curbs.edges(spr.getName());
            // curbs are floor overlays: attached sprites of the floor object, not objects of their own (seen in game)
            List<IsoSpriteInstance> att = obj.getAttachedAnimSprite();
            if (att != null)
                for (int a = 0, na = att.size(); a < na; a++) {
                    IsoSpriteInstance si = att.get(a);
                    IsoSprite ps = si == null ? null : si.getParentSprite();
                    if (ps != null) t.curbs |= Curbs.edges(ps.getName());
                }
            PropertyContainer p = spr.getProperties();
            if (p == null) continue;
            boolean fn = p.has(IsoFlagType.HoppableN) || p.has(IsoFlagType.TallHoppableN);
            boolean fw = p.has(IsoFlagType.HoppableW) || p.has(IsoFlagType.TallHoppableW);
            if (fn || fw) {
                float perm = fencePerm(p.get("Material"));
                if (fn) nPerm = Math.max(nPerm, perm);
                if (fw) wPerm = Math.max(wPerm, perm);
            }
        }

        edge(sq, t, true, nPerm);
        edge(sq, t, false, wPerm);

        if (tree != null) {
            t.trunk = true;
            String name = spriteName(tree);
            if (!evergreen(name)) {
                treeSize = Math.max(1, Math.min(8, tree.getSize()));
                treeMagic = magic(sq);
                treeSpecies = TreeSpecies.of(name);
            }
        } else if (sq.has(IsoFlagType.solid)) {
            t.blockHeight = 1.5f;
            t.blockSurface = ObstacleGrid.SURFACE_WALL;
        } else if (sq.has(IsoFlagType.solidtrans)) {
            t.blockHeight = 1f;
            t.blockPerm = 0.5f;
            t.blockSurface = ObstacleGrid.SURFACE_FENCE;
        }
    }

    private static void edge(IsoGridSquare sq, TileObstacles t, boolean north, float fencePerm) {
        float h;
        float perm = 0f;
        byte surface;
        if (sq.has(north ? IsoFlagType.HoppableN : IsoFlagType.HoppableW)) {
            h = 1f;
            perm = fencePerm;
            surface = ObstacleGrid.SURFACE_FENCE;
        } else if (sq.has(north ? IsoFlagType.TallHoppableN : IsoFlagType.TallHoppableW)) {
            h = 2f;
            perm = fencePerm;
            surface = ObstacleGrid.SURFACE_FENCE;
        } else if (sq.has(IsoFlagType.WallNW) || sq.has(north ? IsoFlagType.WallN : IsoFlagType.WallW)
                || sq.has(north ? IsoFlagType.collideN : IsoFlagType.collideW)
                || sq.has(north ? IsoFlagType.DoorWallN : IsoFlagType.DoorWallW)
                || sq.has(north ? IsoFlagType.WindowN : IsoFlagType.WindowW)) {
            h = TileObstacles.LEVEL_M;
            surface = ObstacleGrid.SURFACE_WALL;
        } else {
            return;
        }
        if (north) {
            t.northHeight = h;
            t.northPerm = perm;
            t.northSurface = surface;
        } else {
            t.westHeight = h;
            t.westPerm = perm;
            t.westSurface = surface;
        }
    }

    static float fencePerm(String material) {
        if ("MetalWire".equals(material)) return 0.7f;
        if ("MetalBars".equals(material)) return 0.8f;
        return 0f;
    }

    static boolean evergreen(String spriteName) {
        return spriteName != null && (spriteName.startsWith("e_americanholly") || spriteName.startsWith("e_canadianhemlock")
                || spriteName.startsWith("e_virginiapine"));
    }

    /** Vanilla's per-square erosion magic number (RECON §5), or the same kind of value from the coordinates. */
    private static float magic(IsoGridSquare sq) {
        ErosionData.Square e = sq.getErosionData();
        if (e != null && e.init) return e.magicNum;
        int h = sq.getX() * 73856093 ^ sq.getY() * 19349663;
        return ((h >>> 1) % 100) / 100f;
    }

    private static String spriteName(IsoObject obj) {
        if (obj == null) return null;
        IsoSprite s = obj.getSprite();
        return s == null ? null : s.getName();
    }
}
