package dev.atang.atlas.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.atang.atlas.client.Terrain;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xaero.map.MapProcessor;
import xaero.common.graphics.renderer.multitexture.MultiTextureRenderTypeRenderer;

@Pseudo
@Mixin(targets="xaero.common.mods.SupportXaeroWorldmap",remap=false)
public abstract class MinimapMixin {
    @Inject(method="drawMinimap",at=@At(value="INVOKE",target="Lxaero/common/mods/SupportXaeroWorldmap;renderChunks"),require=0)
    private void atlas$mini(CallbackInfo ci, @Local(argsOnly=true) PoseStack stack,
           @Local(argsOnly=true,ordinal=0) int cx, @Local(argsOnly=true,ordinal=1) int cz,
           @Local(argsOnly=true,ordinal=2) int minX, @Local(argsOnly=true,ordinal=3) int minZ,
           @Local(argsOnly=true,ordinal=4) int maxX, @Local(argsOnly=true,ordinal=5) int maxZ,
           @Local MapProcessor processor, @Local(ordinal=0) MultiTextureRenderTypeRenderer renderer) {
        Terrain.mini(processor,stack.last().pose(),renderer,cx,cz,minX,minZ,maxX,maxZ);
    }
}
