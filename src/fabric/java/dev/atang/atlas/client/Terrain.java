package dev.atang.atlas.client;

import dev.atang.atlas.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.joml.Matrix4f;
import xaero.map.MapProcessor;
import xaero.map.gui.GuiMap;
import xaero.map.graphics.renderer.multitexture.MultiTextureRenderTypeRenderer;

/** Submit terrain into Xaero's current render pass so camera, pan, zoom, clipping and icons stay native. */
public final class Terrain {
    private Terrain() {}
    public static boolean top() { return AtlasClient.layer == 1; }

    public static Scope view(String dimension,double cameraX,double cameraZ,double scale) {
        var window = Minecraft.getInstance().getWindow();
        double dx = window.getWidth() / (2 * Math.max(0.001,scale));
        double dz = window.getHeight() / (2 * Math.max(0.001,scale));
        return new Scope(Scope.RECT,dimension,clamp(cameraX-dx),clamp(cameraZ-dz),
                clamp(cameraX+dx),clamp(cameraZ+dz));
    }
    private static int clamp(double v) { return (int)Math.max(-Scope.LIMIT,Math.min(Scope.LIMIT,Math.floor(v))); }

    public static void map(GuiMap map, Matrix4f matrix, MultiTextureRenderTypeRenderer renderer,
                           double cx,double cz,double scale) {
        if (scale <= 0 || !ready(map.getMapProcessor())) return;
        Scope bounds = view(AtlasClient.dimension(map),cx,cz,scale);
        int originX = origin(cx,scale), originZ = origin(cz,scale);
        draw(bounds,scale,(x,z,side,texture) -> GuiMap.renderTexturedModalRectWithLighting3(matrix,
                x-originX,z-originZ,side,side,texture.getTextureView(),!top(),renderer));
    }
    private static int origin(double camera,double scale) {
        if (scale >= 1.0) return (int)Math.floor(camera);
        double unit = 1.0/scale;
        return (int)Math.floor(Math.floor(camera/unit)*unit);
    }
    private static boolean ready(MapProcessor processor) {
        if (AtlasClient.layer == 2 || AtlasClient.transfer == null || AtlasClient.transfer.cache() == null ||
                !AtlasClient.transfer.permitted() || processor == null || processor.getMapWorld() == null ||
                processor.getMapWorld().getCurrentDimension() == null) return false;
        int cave = processor.getCurrentCaveLayer();
        return cave == Integer.MAX_VALUE || cave == Integer.MIN_VALUE;
    }
    public static void mini(MapProcessor processor, Matrix4f matrix,
                            xaero.common.graphics.renderer.multitexture.MultiTextureRenderTypeRenderer renderer,
                            int cx,int cz,int minX,int minZ,int maxX,int maxZ) {
        if (!ready(processor) || renderer == null) return;
        String dim = processor.getMapWorld().getCurrentDimension().getDimId().identifier().toString();
        Scope area = new Scope(Scope.RECT,dim,clamp(Math.min(cx-256,minX*64)),clamp(Math.min(cz-256,minZ*64)),
                clamp(Math.max(cx+256,(maxX+1)*64)),clamp(Math.max(cz+256,(maxZ+1)*64)));
        draw(area,1,(x,z,side,texture) -> GuiMap.buildTexturedModalRectWithLighting(matrix,
                renderer.begin(texture.getTextureView()),x-cx,z-cz,side,side));
    }
    private interface Draw { void quad(int x,int z,int size,DynamicTexture tex); }
    private static void draw(Scope area,double scale,Draw submit) {
        int level=0;
        int size=Tile.SIDE;
        while (level < Pyramid.MAX_LEVEL && (size*scale < 88 ||
                ((area.x1()-area.x0())/(long)size+2) * ((area.z1()-area.z0())/(long)size+2) > 112)) {
            size *= 4; level++;
        }
        int shift=Tile.SHIFT+level*2;
        int drawn=0;
        for (int z=area.z0()>>shift;z<=area.z1()>>shift;z++) for (int x=area.x0()>>shift;x<=area.x1()>>shift;x++) {
            if (++drawn>144) return;
            var key = new Pyramid.Key(new Tile(area.dimension(),x,z),level);
            var tex = AtlasClient.textures.texture(AtlasClient.transfer.cache(),key);
            if (tex != null) submit.quad(x<<shift,z<<shift,size,tex);
        }
    }
}
