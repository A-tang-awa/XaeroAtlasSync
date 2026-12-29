package dev.atang.atlas.client;

import dev.atang.atlas.Scope;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Matrix4f;
import org.slf4j.LoggerFactory;
import xaero.map.WorldMap;
import xaero.map.graphics.renderer.multitexture.MultiTextureRenderTypeRenderer;
import xaero.map.gui.*;
import java.lang.reflect.Field;

/** Capture the two native terrain batches without rewriting the very large GuiMap method. */
public final class MapPass {
    private static Field x,z,scale,selection;
    private static GuiMap screen;
    private static GuiGraphicsExtractor graphics;
    private static MultiTextureRenderTypeRenderer upper;
    private static int pass;
    private static boolean failed;
    private static Scope last;

    private static Field field(String name) throws NoSuchFieldException {
        Field field=GuiMap.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    static void install() {
        try {
            x=field("cameraX"); z=field("cameraZ"); scale=field("scale");
            try { selection=field("mapTileSelection"); } catch (NoSuchFieldException ignored) {}
        } catch (ReflectiveOperationException e) { disable(e); return; }
        ScreenEvents.AFTER_INIT.register((mc,s,width,height) -> {
            if (!(s instanceof GuiMap map)) return;
            AtlasClient.button(map,() -> view(map),() -> last);
            ScreenEvents.beforeExtract(s).register((current,g,mx,my,dt) -> {
                screen=map;
                graphics=g;
                pass=0;
                upper=null;
                remember(map);
            });
            ScreenEvents.afterExtract(s).register((current,g,mx,my,dt) -> clear());
        });
    }
    private static void clear() { screen=null; graphics=null; upper=null; }
    static void reset() { clear(); last=null; }
    private static Scope view(GuiMap map) {
        try {
            return Terrain.view(AtlasClient.dimension(map),x.getDouble(map),z.getDouble(map),scale.getDouble(map));
        } catch (IllegalAccessException ex) { throw new IllegalStateException(ex); }
    }
    private static void remember(GuiMap map) {
        if (selection == null) return;
        try {
            MapTileSelection s = (MapTileSelection)selection.get(map);
            if (s == null || (s.getLeft()==s.getRight() && s.getTop()==s.getBottom())) return;
            last = new Scope(Scope.RECT,AtlasClient.dimension(map),s.getLeft()<<4,s.getTop()<<4,
                    (s.getRight()<<4)+15,(s.getBottom()<<4)+15);
        } catch (IllegalAccessException | IllegalArgumentException ignored) { last=null; }
    }
    public static void begin(MultiTextureRenderTypeRenderer renderer) {
        if (screen == null || failed) return;
        if (++pass == 1 && !Terrain.top()) draw(renderer);
        if (pass == 2 && Terrain.top()) upper=renderer;
    }
    public static void finish(MultiTextureRenderTypeRenderer renderer) {
        if (renderer == upper && !failed && screen != null) { upper=null; draw(renderer); }
    }
    private static void draw(MultiTextureRenderTypeRenderer renderer) {
        try {
            Matrix4f matrix = WorldMap.worldMapClientOnly.getMapScreenPoseStack().last().pose();
            Terrain.map(screen,matrix,renderer,x.getDouble(screen),z.getDouble(screen),scale.getDouble(screen));
        } catch (IllegalAccessException | RuntimeException | LinkageError ex) { disable(ex); }
    }
    private static void disable(Throwable e) {
        failed=true;
        LoggerFactory.getLogger("AtlasSync").error("Incompatible world map renderer. Atlas layer disabled.", e);
    }
}
