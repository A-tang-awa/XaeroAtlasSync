package dev.atang.atlas.mixin;

import dev.atang.atlas.client.MapPass;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xaero.map.graphics.CustomRenderTypes;
import xaero.map.graphics.renderer.multitexture.MultiTextureRenderTypeRenderer;

/** GuiMap is too large for a frame-recomputing mixin on some ASM versions. */
@Pseudo
@Mixin(targets="xaero.map.graphics.renderer.multitexture.MultiTextureRenderTypeRenderer",remap=false)
public abstract class WorldMapMixin {
    @Shadow private RenderType renderType;

    @Inject(method="init",at=@At("RETURN"))
    private void atlas$begin(CallbackInfo ci) {
        if (renderType == CustomRenderTypes.MAP)
            MapPass.begin((MultiTextureRenderTypeRenderer)(Object)this);
    }

    @Inject(method="draw",at=@At("HEAD"))
    private void atlas$finish(CallbackInfo ci) {
        if (renderType == CustomRenderTypes.MAP)
            MapPass.finish((MultiTextureRenderTypeRenderer)(Object)this);
    }
}
